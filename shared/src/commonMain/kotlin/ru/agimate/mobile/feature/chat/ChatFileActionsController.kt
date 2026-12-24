package ru.agimate.mobile.feature.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.files.FileStore
import ru.agimate.mobile.core.files.HtmlPreviewState
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.platform.ExternalActions
import ru.agimate.mobile.core.share.FileNotice
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.WebchatRepository

/**
 * Файловые действия чата: открыть, сохранить и поделиться вложением, наружу — текст сообщения.
 *
 * Не ViewModel: файловые действия и строка о них; тесты — без Android и Compose, как у
 * [ChatSessionsController]. `ChatViewModel` создаёт контроллер и складывает его [noticeState] в
 * состояние экрана.
 *
 * Скачивание — одно за раз: 50 МБ по мобильной сети качаются небыстро, и второй тап не должен
 * запускать вторую загрузку. `403` на скачивании значит протухшую подпись, а не запрет: файл на
 * месте, поэтому делается вторая и последняя попытка со свежей ссылкой из истории.
 */
class ChatFileActionsController(
    private val repository: WebchatRepository,
    private val files: FileStore,
    private val externalActions: ExternalActions,
    private val origins: OriginProvider,
    private val scope: CoroutineScope,
    private val activeSessionId: () -> String?,
    private val nextPage: () -> Int,
    private val onUrlPatched: (fileId: String, version: Int, url: String) -> Unit,
) {

    private val _notice = MutableStateFlow<FileNotice?>(null)
    val noticeState: StateFlow<FileNotice?> = _notice.asStateFlow()

    private val _htmlPreview = MutableStateFlow<HtmlPreviewState?>(null)
    val htmlPreviewState: StateFlow<HtmlPreviewState?> = _htmlPreview.asStateFlow()

    /** Дело с файлом — одно за раз; строка о нём — тоже одна. */
    private var fileJob: Job? = null

    /** Вложение, открытое в HTML-предпросмотре, и номер его загрузки против опоздавших ответов. */
    private var htmlTarget: Attachment? = null
    private var htmlGeneration = 0

    /** Вложения (id и версия), за свежей подписью которых уже ходили ради картинки. */
    private val refreshedImages = mutableSetOf<String>()
    private var noticeJob: Job? = null

    /** Текст сообщения — наружу. Вложения у сообщения свои действия, они не про текст. */
    fun shareMessage(message: ChatMessage) {
        val text = message.text?.takeIf { it.isNotBlank() } ?: return
        scope.launch { externalActions.shareText(text) }
    }

    fun copyMessage(message: ChatMessage) {
        val text = message.text?.takeIf { it.isNotBlank() } ?: return
        scope.launch {
            externalActions.copyText(text)
            if (!externalActions.clipboardConfirmsItself) notice(uiText(Res.string.file_copied))
        }
    }

    fun openAttachment(attachment: Attachment) = withFile(attachment, Res.string.file_opening) { file ->
        externalActions.openFile(files.cache(file), file.mime)
        null
    }

    fun shareAttachment(attachment: Attachment) = withFile(attachment, Res.string.file_preparing) { file ->
        externalActions.shareFile(files.cache(file), file.mime)
        null
    }

    /**
     * Открыть HTML-вложение предпросмотром, а не чужим приложением.
     *
     * Скачивание и повтор на протухшую подпись те же, что у [openAttachment], но результат ложится
     * в [htmlPreviewState]: системный браузер получает HTML только явным действием из оверлея.
     * Ошибка показывается в самом предпросмотре, а не общей строкой уведомления.
     */
    fun openHtmlAttachment(attachment: Attachment) {
        if (attachment.fileId == null) {
            // Своё сообщение, пока сервер не подтвердил отправку: файла на той стороне ещё нет.
            notice(uiText(Res.string.file_not_uploaded_yet), failed = true)
            return
        }
        if (fileJob?.isActive == true) return
        clearNotice()
        htmlTarget = attachment
        val generation = ++htmlGeneration
        val name = attachment.name.orEmpty()
        _htmlPreview.value = HtmlPreviewState.Loading(name)
        fileJob = scope.launch {
            try {
                withFreshLink(attachment) { file ->
                    val cached = files.cache(file)
                    if (generation == htmlGeneration) {
                        _htmlPreview.value = HtmlPreviewState.Ready(name, cached, attachment.mime)
                    }
                    null
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (generation == htmlGeneration) {
                    _htmlPreview.value = HtmlPreviewState.Failed(name, e.toApiException().text)
                }
            }
        }
    }

    fun retryHtmlPreview() {
        val target = htmlTarget ?: return
        openHtmlAttachment(target)
    }

    fun closeHtmlPreview() {
        // Отмена и смена поколения: ответ, пришедший после закрытия, не должен воскресить оверлей.
        fileJob?.cancel()
        htmlGeneration++
        htmlTarget = null
        _htmlPreview.value = null
    }

    fun saveAttachment(attachment: Attachment) = withFile(attachment, Res.string.file_saving) { file ->
        uiText(
            when (files.save(file)) {
                SavedTo.GALLERY -> Res.string.file_saved_gallery
                SavedTo.DOWNLOADS -> Res.string.file_saved_downloads
                SavedTo.DOCUMENTS -> Res.string.file_saved_documents
            }
        )
    }

    /** Разрешения на память не дали. Промолчать нельзя: нажатие осталось бы без всякого ответа. */
    fun onSaveDenied() = notice(uiText(Res.string.file_save_denied), failed = true)

    /** Снимок не состоялся: файл негде завести или камеры не нашлось. */
    fun onPhotoFailed() = notice(uiText(Res.string.error_photo_failed), failed = true)

    /**
     * Общая обвязка действий с файлом: скачать его нужно всем троим, и все трое делают это не
     * мгновенно.
     *
     * [block] возвращает строку, которой заканчивается дело, или `null`, если дальше говорит уже
     * не приложение: диалог выбора и так виден, и подпись под ним была бы лишней.
     */
    private fun withFile(
        attachment: Attachment,
        progress: StringResource,
        block: suspend (RemoteFile) -> UiText?,
    ) {
        if (attachment.fileId == null) {
            // Своё сообщение, пока сервер не подтвердил отправку: файла на той стороне ещё нет.
            notice(uiText(Res.string.file_not_uploaded_yet), failed = true)
            return
        }
        // Второй тап не запускает вторую закачку: 50 МБ по мобильной сети качаются небыстро.
        if (fileJob?.isActive == true) return

        fileJob = scope.launch {
            working(progress)
            try {
                val done = withFreshLink(attachment, block)
                if (done == null) clearNotice() else notice(done)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                notice(e.toApiException().text, failed = true)
            }
        }
    }

    /**
     * Одна повторная попытка со свежей подписью.
     *
     * `403` на скачивании значит, что переписка открыта давно: подпись живёт пятнадцать минут. Файл
     * при этом на месте, и говорить человеку про доступ — врать. Ссылки нет вовсе у только что
     * отправленного своего вложения — там она и не приходила, и путь ровно тот же.
     *
     * Не нашлось в истории — вложение пропало вместе с сообщением. Удалённый или истёкший файл
     * скажет о себе сам: по свежей подписи придёт `404`.
     */
    private suspend fun withFreshLink(
        attachment: Attachment,
        block: suspend (RemoteFile) -> UiText?,
    ): UiText? {
        val fileId = checkNotNull(attachment.fileId)
        val address = attachment.url?.takeIf { it.isNotBlank() }?.let(origins::fileUrl)
        if (address != null) {
            try {
                return block(attachment.remote(address))
            } catch (_: ApiException.Forbidden) {
                // Ниже — вторая и последняя попытка.
            }
        }

        val fresh = freshUrl(attachment) ?: throw ApiException.NotFound(
            uiText(Res.string.error_file_gone),
            "file $fileId v${attachment.version} gone from history",
        )
        // Вложение запоминает новый адрес: следующему действию ходить за ним второй раз незачем.
        onUrlPatched(fileId, attachment.version, fresh)
        // Повтор предпросмотра после свежей подписи должен идти по уже обновлённому адресу.
        htmlTarget = htmlTarget?.let { target ->
            if (target.fileId == fileId && target.version == attachment.version) {
                target.copy(url = fresh)
            } else {
                target
            }
        }
        return block(attachment.remote(origins.fileUrl(fresh)))
    }

    /**
     * Картинка не нарисовалась. Почти всегда это протухшая подпись, а не потерянный доступ, — идём
     * за свежей, и пузырь перерисуется сам по новому адресу.
     *
     * Загрузчик картинок не сообщает код отказа, поэтому от бесконечного круга спасает только
     * память о том, за какими файлами уже ходили: оборванная сеть иначе гоняла бы перезапрос
     * столько раз, сколько лента успеет перерисоваться.
     */
    fun onImageFailed(attachment: Attachment) {
        val fileId = attachment.fileId ?: return
        if (!refreshedImages.add("$fileId@${attachment.version}")) return
        scope.launch {
            val fresh = runCatching { freshUrl(attachment) }.getOrNull() ?: return@launch
            onUrlPatched(fileId, attachment.version, fresh)
        }
    }

    /**
     * Свежая подпись — из истории, а не из листинга файлов: листинг подписывает текущую версию, а
     * вложению нужна своя. Сообщение лежит не глубже загруженного лентой; страница сверху — запас на
     * то, что живые сообщения сдвинули его вниз.
     */
    private suspend fun freshUrl(attachment: Attachment): String? {
        val id = activeSessionId() ?: return null
        return repository.freshAttachmentUrl(
            sessionId = id,
            fileId = attachment.fileId ?: return null,
            version = attachment.version,
            pages = nextPage() + 1,
        )
    }

    private fun Attachment.remote(address: String) =
        RemoteFile(id = fileId, url = address, name = name, mime = mime, version = version)

    /** Строка о том, что уже случилось: гаснет сама — держать её на экране незачем. */
    fun notice(text: UiText, failed: Boolean = false) {
        noticeJob?.cancel()
        _notice.value = FileNotice(text, failed)
        noticeJob = scope.launch {
            delay(NOTICE_MILLIS)
            _notice.value = null
        }
    }

    /** Строка о том, что происходит прямо сейчас: она и есть признак работы, гаснуть ей нельзя. */
    private fun working(text: StringResource) {
        noticeJob?.cancel()
        _notice.value = FileNotice(uiText(text))
    }

    private fun clearNotice() {
        noticeJob?.cancel()
        _notice.value = null
    }

    private companion object {
        /** Сколько висит строка о законченном деле с файлом. */
        const val NOTICE_MILLIS = 4_000L
    }
}
