package ru.agimate.mobile.testing

import kotlin.random.Random
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import okio.ByteString.Companion.toByteString
import ru.agimate.mobile.core.auth.AuthConfig
import ru.agimate.mobile.core.auth.OAuthRedirectConfig
import ru.agimate.mobile.core.files.FileStore
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.platform.Crypto
import ru.agimate.mobile.core.platform.ExternalActions
import ru.agimate.mobile.core.platform.LocaleProvider
import ru.agimate.mobile.core.platform.Logger
import ru.agimate.mobile.core.platform.NetworkMonitor
import ru.agimate.mobile.core.platform.PlatformFormatters
import ru.agimate.mobile.core.platform.SecretCipher
import ru.agimate.mobile.core.platform.SettingsStore
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import kotlin.time.Instant

/**
 * Общие фейки платформенных контрактов для тестов в `commonTest`.
 *
 * Ведут себя как временные Android-реализации по контракту: те же имена файлов и ключей, та же
 * типизация значений и та же семантика отсутствия секрета.
 */

/**
 * [SettingsStore] в памяти: значения хранятся по файлам и ключам как есть, без диска.
 */
class InMemorySettingsStore : SettingsStore {
    private val files = mutableMapOf<String, MutableMap<String, Any>>()

    override fun getString(file: String, key: String): String? = files[file]?.get(key) as? String

    override fun putString(file: String, key: String, value: String, sync: Boolean) {
        put(file, key, value)
    }

    override fun getInt(file: String, key: String, default: Int): Int =
        (files[file]?.get(key) as? Int) ?: default

    override fun putInt(file: String, key: String, value: Int, sync: Boolean) {
        put(file, key, value)
    }

    override fun getLong(file: String, key: String, default: Long): Long =
        (files[file]?.get(key) as? Long) ?: default

    override fun putLong(file: String, key: String, value: Long, sync: Boolean) {
        put(file, key, value)
    }

    override fun getBoolean(file: String, key: String, default: Boolean): Boolean =
        (files[file]?.get(key) as? Boolean) ?: default

    override fun putBoolean(file: String, key: String, value: Boolean, sync: Boolean) {
        put(file, key, value)
    }

    override fun remove(file: String, key: String, sync: Boolean) {
        files[file]?.remove(key)
    }

    override fun clear(file: String, sync: Boolean) {
        files.remove(file)
    }

    private fun put(file: String, key: String, value: Any) {
        files.getOrPut(file) { mutableMapOf() }[key] = value
    }
}

/**
 * [SecretCipher] с обратимым префиксом: шифротекст — префикс плюс исходная строка. Строка без
 * префикса считается нечитаемой, как повреждённый шифротекст на Android.
 */
class FakeSecretCipher : SecretCipher {
    /** Алиасы, для которых вызывали [dropKey]: тесты проверяют по ним перевыпуск ключа. */
    val droppedKeys: List<String> get() = dropped.toList()

    private val dropped = mutableListOf<String>()

    override fun encrypt(alias: String, plain: String): String = PREFIX + plain

    override fun decrypt(alias: String, encoded: String): String? =
        if (encoded.startsWith(PREFIX)) encoded.removePrefix(PREFIX) else null

    override fun dropKey(alias: String) {
        dropped += alias
    }

    private companion object {
        const val PREFIX = "fake:"
    }
}

/**
 * [Crypto] для тестов PKCE: SHA-256 и base64url без паддинга через okio, случайные байты —
 * псевдослучайный генератор с фиксированным seed по умолчанию (воспроизводимость тестов).
 */
class FakeCrypto(
    private val random: Random = Random(0x5EED),
) : Crypto {
    override fun sha256(input: ByteArray): ByteArray =
        input.toByteString().sha256().toByteArray()

    override fun base64UrlNoPad(bytes: ByteArray): String =
        bytes.toByteString().base64Url(includePadding = false)

    override fun randomBytes(size: Int): ByteArray = random.nextBytes(size)
}

/**
 * [Logger], копящий записи в памяти для проверок.
 */
class RecordingLogger : Logger {
    enum class Level { DEBUG, WARN, ERROR }

    data class Entry(
        val level: Level,
        val tag: String,
        val message: String,
        val throwable: Throwable? = null,
    )

    private val recorded = mutableListOf<Entry>()

    /** Записи в порядке поступления. */
    val entries: List<Entry> get() = recorded.toList()

    override fun debug(tag: String, message: String) {
        recorded += Entry(Level.DEBUG, tag, message)
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        recorded += Entry(Level.WARN, tag, message, throwable)
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        recorded += Entry(Level.ERROR, tag, message, throwable)
    }

    fun clear() {
        recorded.clear()
    }
}

/**
 * [LocaleProvider] с задаваемыми языками и выбором в памяти.
 */
class FakeLocaleProvider(
    override var preferredTag: String = "en",
    override var systemTags: List<String> = listOf("en"),
) : LocaleProvider {
    override val selected = MutableStateFlow<String?>(null)

    override fun choose(tag: String?): Boolean {
        selected.value = tag
        preferredTag = tag ?: preferredTag
        return false
    }

    override fun sync() = Unit
}

/**
 * [PlatformFormatters] без платформы: даты и время считаются через kotlinx-datetime в формате,
 * одинаковом для всех локалей, а размер файла — в байтах. Нужен, чтобы проверять логику
 * [ru.agimate.mobile.core.ui.format.TimeFormat] (сегодня/вчера, смещения GMT, форматы дат) без
 * зависимости от правил форматирования конкретной платформы.
 */
class FakePlatformFormatters(
    override var localeTag: String = "en",
) : PlatformFormatters {

    override fun timeOfDay(moment: Instant, zoneId: String, localeTag: String): String {
        val local = moment.toLocalDateTime(TimeZone.of(zoneId))
        return "${local.hour.pad2()}:${local.minute.pad2()}"
    }

    override fun fullDate(moment: Instant, zoneId: String, localeTag: String): String {
        val date = moment.toLocalDateTime(TimeZone.of(zoneId)).date
        return "${date.day.pad2()}.${date.month.number.pad2()}.${date.year}"
    }

    override fun dayAndMonth(moment: Instant, zoneId: String, localeTag: String): String {
        val date = moment.toLocalDateTime(TimeZone.of(zoneId)).date
        return "${date.day.pad2()}.${date.month.number.pad2()}"
    }

    override fun fileSize(bytes: Long): String = "$bytes B"

    private fun Int.pad2(): String = toString().padStart(2, '0')
}

/**
 * Платформенный адрес возврата для тестов.
 *
 * Отдаёт из [queue] заданный redirect, а без очереди — [redirect]; считает открытия и закрытия
 * круга, умеет упасть на открытии ([openError]) и доставить колбэк в [callbacks].
 */
class FakeOAuthRedirectConfig(
    var redirect: String = AuthConfig.schemeRedirect,
    override val acceptsLoopbackRedirects: Boolean = false,
) : OAuthRedirectConfig {
    val opened = mutableListOf<String>()
    var closed = 0
    var openError: Throwable? = null
    private val queue = ArrayDeque<String>()
    private val channel = Channel<String>(Channel.BUFFERED)
    override val callbacks: Flow<String> = channel.receiveAsFlow()

    fun enqueue(redirect: String) {
        queue.addLast(redirect)
    }

    override suspend fun openRound(): String {
        openError?.let { throw it }
        val next = queue.removeFirstOrNull() ?: redirect
        opened += next
        return next
    }

    override fun closeRound() {
        closed++
    }

    fun deliver(url: String) {
        channel.trySend(url)
    }
}

/**
 * Единый тестовый [AppConfig] для новых тестов: прод-адреса и выключенные dev-переключатели.
 * Старые тесты держат свои копии — их не трогаем, чтобы не расширять дифф.
 */
fun testAppConfig(debug: Boolean = true): AppConfig = AppConfig(
    debug = debug,
    apiOrigin = "https://api.agimate.io",
    siteOrigin = "https://agimate.io",
    allowOriginOverride = false,
    useAppLink = false,
    rustoreProjectId = "",
    appVersionName = "test",
)

/**
 * [CachedFile] со значением: data class, чтобы тесты сравнивали его целиком, как платформа —
 * непрозрачный маркер.
 */
data class FakeCachedFile(val path: String?) : CachedFile

/**
 * [FileStore] в памяти: запоминает, что просили скачать и сохранить, и позволяет подменить
 * результат сохранения или поведение кэширования (например, удержать его до [onCache]).
 */
class FakeFileStore : FileStore {
    var onCache: suspend (RemoteFile) -> CachedFile = { FakeCachedFile(it.id) }
    var saveResult: SavedTo = SavedTo.DOWNLOADS

    val cached = mutableListOf<RemoteFile>()
    val saved = mutableListOf<RemoteFile>()
    var cleared = 0

    override suspend fun cache(file: RemoteFile): CachedFile {
        // Запись до вызова: тест на single-flight проверяет, что вторая попытка не дошла до onCache.
        cached += file
        return onCache(file)
    }

    override suspend fun save(file: RemoteFile): SavedTo {
        saved += file
        return saveResult
    }

    override fun clear() {
        cleared++
    }
}

/**
 * [ExternalActions], записывающие вызовы для проверок; [openUrl] всегда «удался».
 */
class RecordingExternalActions(
    override val clipboardConfirmsItself: Boolean = false,
) : ExternalActions {
    val copied = mutableListOf<String>()
    val sharedTexts = mutableListOf<String>()
    val openedUrls = mutableListOf<String>()
    val openedFiles = mutableListOf<Pair<CachedFile, String?>>()
    val sharedFiles = mutableListOf<Pair<CachedFile, String?>>()
    val openedHtmlInBrowser = mutableListOf<Pair<CachedFile, String?>>()

    override suspend fun copyText(text: String) {
        copied += text
    }

    override suspend fun shareText(text: String) {
        sharedTexts += text
    }

    override suspend fun openUrl(url: String): Boolean {
        openedUrls += url
        return true
    }

    override suspend fun openFile(file: CachedFile, mime: String?) {
        openedFiles += file to mime
    }

    override suspend fun shareFile(file: CachedFile, mime: String?) {
        sharedFiles += file to mime
    }

    override suspend fun openHtmlInBrowser(file: CachedFile, mime: String?): Boolean {
        openedHtmlInBrowser += file to mime
        return true
    }
}

/**
 * [NetworkMonitor] с ручной эмиссией события «сеть появилась».
 */
class MutableNetworkMonitor : NetworkMonitor {
    private val _becameAvailable = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val becameAvailable: SharedFlow<Unit> = _becameAvailable.asSharedFlow()

    /** Сеть «вернулась» по команде теста. */
    fun emit() {
        _becameAvailable.tryEmit(Unit)
    }
}
