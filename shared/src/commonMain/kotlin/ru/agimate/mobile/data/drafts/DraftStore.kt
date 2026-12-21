package ru.agimate.mobile.data.drafts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.di.ApplicationScope
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.platform.SecretCipher
import ru.agimate.mobile.core.platform.SettingsStore
import ru.agimate.mobile.data.files.AttachmentUploader
import ru.agimate.mobile.data.files.PendingAttachment
import kotlin.time.Clock

/**
 * Черновики переписок — то, что набрано, но не отправлено.
 *
 * Живёт дольше экрана намеренно. `ChatViewModel` привязан к записи маршрута и умирает при переходе
 * в соседнюю переписку; композер, лежащий в нём, умирал вместе с ним. Здесь же он общий, и экран
 * его только рисует.
 *
 * Отсюда же берётся загрузка вложения: она идёт в области приложения, а не экрана. Раньше уход из
 * переписки её отменял — файл терялся молча, и черновик, теряющий вложение при уходе, был бы
 * половиной решения.
 *
 * **Шифруется тем же способом, что токены.** Приложение не держит на устройстве ничего из
 * переписки: история всегда с сервера, файлы — в кэше и по подписанной ссылке. Черновик стал бы
 * единственным пользовательским текстом на диске, и лежать открытым ему незачем.
 */
@SingleIn(AppScope::class)
class DraftStore @Inject constructor(
    private val settings: SettingsStore,
    private val cipher: SecretCipher,
    private val uploader: AttachmentUploader,
    @param:ApplicationScope private val scope: CoroutineScope,
) : DraftGate {
    private val lock = SynchronizedObject()

    private val _drafts = MutableStateFlow<Map<String, Draft>>(emptyMap())
    private val exposed = _drafts.asStateFlow()

    private var loaded = false
    private var persistJob: Job? = null

    init {
        // Прогрев хранилища не с главного потока. Само по себе первое чтение случилось бы на нём —
        // черновики спрашивают ViewModel'и при старте экрана, — а это файл настроек плюс круг
        // в Keystore за расшифровкой: десятки миллисекунд, изредка больше.
        scope.launch { ensureLoaded() }
    }

    /** Все черновики, по идентификатору переписки. На него подписаны оба списка. */
    val drafts: StateFlow<Map<String, Draft>>
        get() {
            ensureLoaded()
            return exposed
        }

    fun draft(sessionId: String): Draft? {
        ensureLoaded()
        return _drafts.value[sessionId]
    }

    fun setText(sessionId: String, agentId: String?, text: String) {
        update(sessionId, agentId) { it.copy(text = text) }
    }

    /**
     * Приложить выбранное. Незагруженное отсюда же и загружается — в области приложения, чтобы уход
     * с экрана его не отменил.
     */
    fun attach(sessionId: String, agentId: String?, items: List<PendingAttachment>) {
        if (items.isEmpty()) return
        update(sessionId, agentId) { it.copy(attachments = it.attachments + items) }
        items.filter { it.fileId == null }.forEach { upload(it) }
    }

    fun removeAttachment(sessionId: String, localId: String) {
        update(sessionId, agentId = null) { draft ->
            draft.copy(attachments = draft.attachments.filterNot { it.localId == localId })
        }
    }

    /**
     * Вложения, которых на сервере уже нет: их убирает проверка при открытии экрана.
     *
     * Именно вычитание из текущего состояния, а не замена списком от проверявшего: пока шли её
     * сетевые запросы, человек мог что-то приложить или убрать, и снимок на момент открытия экрана
     * затёр бы эти правки.
     */
    fun removeAttachments(sessionId: String, fileIds: Set<String>) {
        if (fileIds.isEmpty()) return
        update(sessionId, agentId = null, touch = false) { draft ->
            draft.copy(attachments = draft.attachments.filterNot { it.fileId in fileIds })
        }
    }

    /** Черновика больше нет: сообщение ушло, переписка закрыта, поле очищено. */
    override fun clear(key: String) {
        ensureLoaded()
        if (_drafts.value[key] == null) return
        _drafts.update { it - key }
        schedulePersist()
    }

    /**
     * Вернуть снимок черновика после неудачной отправки. Загрузку из него не запускаем: у
     * загруженных вложений есть `fileId`, а недогруженные просто пережидают следующую попытку.
     */
    override fun restore(key: String, agentId: String?, text: String, attachments: List<PendingAttachment>) {
        ensureLoaded()
        _drafts.update {
            it.withRestored(key, agentId, text, attachments, Clock.System.now().toEpochMilliseconds())
        }
        schedulePersist()
    }

    /** Перенести черновик с ключа агента на ключ созданной сессии. */
    override fun move(from: String, to: String) {
        ensureLoaded()
        _drafts.update { it.withMoved(from, to, Clock.System.now().toEpochMilliseconds()) }
        schedulePersist()
    }

    /**
     * Выход из аккаунта. Черновик — текст человека, и уходит он вместе с токенами.
     *
     * Мимо дебаунса и с `commit`: отложенная запись с асинхронным `apply` оставляла бы окно, в
     * котором процесс убит, а на диске лежат черновики. Ценой промедления здесь платил бы не тот,
     * кто выходит, а тот, кто войдёт следующим и увидит чужой незаконченный текст.
     *
     * Зачистка безусловная: даже при пустой карте в памяти на диске мог остаться снимок от
     * записи, обогнавшей выход.
     */
    fun clear() {
        synchronized(lock) {
            ensureLoadedLocked()
            persistJob?.cancel()
            _drafts.value = emptyMap()
            settings.remove(FILE, KEY_PAYLOAD, sync = true)
        }
    }

    /**
     * Записать немедленно. Зовётся при остановке экрана: до `onCleared` дело доходит не всегда, а
     * набранное к этому моменту уже жалко.
     *
     * Сама запись всё же в фоне: остановка экрана — это и каждое сворачивание, гонять Keystore на
     * главном потоке при каждом из них слишком дорого за окно в мгновение между запуском корутины
     * и смертью процесса. С чужой доживающей записью не гоняемся — [persist] сериализован.
     */
    fun flush() {
        persistJob?.cancel()
        scope.launch { persist() }
    }

    // ---------------------------------------------------------------- внутри

    private fun upload(item: PendingAttachment) {
        scope.launch {
            uploader.upload(item)
                .onSuccess { fileId ->
                    patchAttachment(item.localId) { it.copy(fileId = fileId, uploading = false) }
                }
                .onFailure { error ->
                    patchAttachment(item.localId) {
                        it.copy(uploading = false, error = error.toApiException().text)
                    }
                }
        }
    }

    /**
     * Догрузка ищет вложение по всей карте, а не по исходному ключу: пока файл загружался,
     * черновик мог переехать под ключ созданной сессии.
     */
    private fun patchAttachment(localId: String, transform: (PendingAttachment) -> PendingAttachment) {
        ensureLoaded()
        _drafts.update { it.withAttachmentPatched(localId, transform) }
        schedulePersist()
    }

    /**
     * Опустевший черновик не хранится: пустая строка в списке выглядела бы как забытое сообщение.
     *
     * `agentId` берётся из вызова, только когда он там есть: правки вроде «загрузка дошла» его не
     * знают, и затирать им уже записанный нельзя.
     *
     *
     * `touch = false` — для правок не руками: по `updatedAt` контакт выбирает, какой из черновиков
     * показать и куда вести тапом, и дошедшая через минуты фоновая загрузка иначе переключала бы
     * этот выбор с черновика, который человек набирает сейчас, на тот, что он давно оставил.
     */
    private fun update(
        sessionId: String,
        agentId: String?,
        touch: Boolean = true,
        transform: (Draft) -> Draft,
    ) {
        ensureLoaded()
        _drafts.update { current ->
            val before = current[sessionId] ?: Draft(sessionId = sessionId, agentId = agentId)
            val after = transform(before).copy(
                agentId = agentId ?: before.agentId,
                updatedAt = if (touch) Clock.System.now().toEpochMilliseconds() else before.updatedAt,
            )
            if (after.isEmpty) current - sessionId else current + (sessionId to after)
        }
        schedulePersist()
    }

    /**
     * Запись отложенная: набор слова иначе стоил бы шифрования на каждую букву. Потерять при этом
     * можно только последние полсекунды — экран при остановке всё равно зовёт [flush].
     */
    private fun schedulePersist() {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(PERSIST_DELAY_MILLIS)
            persist()
        }
    }

    /**
     * Запись сериализована: точек приостановки внутри нет, и отмена уже начатую не остановит —
     * без замка [flush] мог бы гоняться с доживающей отложенной записью, и последним на диск лёг
     * бы старший снимок. Снимок берётся под замком по той же причине. `commit`, а не `apply`:
     * запись по остановке экрана — последняя перед возможной смертью процесса.
     *
     * Отказ шифрования — не повод падать: Keystore на части прошивок болеет (битая запись ключа,
     * занятый демон), а сюда приводит каждая набранная буква. Сначала ключ перевыпускается —
     * прежний снимок всё равно перезаписывается целиком, — а если не помогло, запись пропускается:
     * потерянный черновик дешевле процесса, падающего при наборе.
     */
    private fun persist() {
        synchronized(lock) {
            val payload = DraftCodec.encode(_drafts.value.values)
            val encrypted = runCatching { cipher.encrypt(KEY_ALIAS, payload) }
                .recoverCatching {
                    cipher.dropKey(KEY_ALIAS)
                    cipher.encrypt(KEY_ALIAS, payload)
                }
                .getOrNull() ?: return
            settings.putString(FILE, KEY_PAYLOAD, encrypted, sync = true)
        }
    }

    private fun ensureLoaded() {
        synchronized(lock) { ensureLoadedLocked() }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true

        val encoded = settings.getString(FILE, KEY_PAYLOAD) ?: return
        val raw = cipher.decrypt(KEY_ALIAS, encoded)
        if (raw == null) {
            // Ключ перевыпущен, файл повреждён, бэкап с чужого устройства — держать мусор незачем.
            settings.remove(FILE, KEY_PAYLOAD)
            return
        }
        _drafts.value = DraftCodec.decode(raw)
    }

    companion object {
        /**
         * Ключ черновика новой сессии у агента: сессии ещё нет, а набранное уже есть. В общем
         * на всё приложение хранилище он обязан различаться по агенту, иначе черновики столкнутся.
         */
        fun draftKey(agentId: String): String = "draft:$agentId"

        private const val FILE = "agimate.drafts"
        private const val KEY_PAYLOAD = "drafts"
        private const val KEY_ALIAS = "agimate.drafts.key"
        private const val PERSIST_DELAY_MILLIS = 500L
    }
}
