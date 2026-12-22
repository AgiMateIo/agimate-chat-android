package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import okio.ByteString
import ru.agimate.mobile.core.auth.AuthConfig
import ru.agimate.mobile.core.auth.OAuthRedirectConfig
import ru.agimate.mobile.core.files.FileStore
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.AppVisibility
import ru.agimate.mobile.core.platform.BrowserLauncher
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.platform.Crypto
import ru.agimate.mobile.core.platform.DeviceInfo
import ru.agimate.mobile.core.platform.ExternalActions
import ru.agimate.mobile.core.platform.HttpEngine
import ru.agimate.mobile.core.platform.LocaleProvider
import ru.agimate.mobile.core.platform.Logger
import ru.agimate.mobile.core.platform.MotionScale
import ru.agimate.mobile.core.platform.NetworkMonitor
import ru.agimate.mobile.core.platform.PlatformFormatters
import ru.agimate.mobile.core.platform.SecretCipher
import ru.agimate.mobile.core.platform.SettingsStore
import ru.agimate.mobile.core.push.NotificationPresenter
import ru.agimate.mobile.core.push.PushMessage
import ru.agimate.mobile.core.push.PushTransport
import ru.agimate.mobile.core.realtime.RealtimeTransportFactory
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import kotlin.time.Instant

/**
 * Временные iOS-биндинги до Task 2–4/6.
 *
 * Пока постоянные iOS-сервисы не написаны, этот контейнер — единственный источник платформенных
 * контрактов для графа [AppGraph]: Metro проверяет зависимости на каждой цели, и без биндингов
 * цель iOS не собирается. Все реализации — явные `@Provides`-заглушки, без `@ContributesBinding`
 * в других файлах, чтобы не было дублей. Замены по задачам:
 * - Task 2: `SettingsStore`, `SecretCipher`, `Crypto`, `DeviceInfo`, `Logger`, `MotionScale`,
 *   `PlatformFormatters`, `LocaleProvider`, `NetworkMonitor`, `HttpEngine`, `PushTransport`,
 *   `NotificationPresenter`, `AppConfig`, `RealtimeTransportFactory`, `AppVisibility`;
 * - Task 3: `OAuthRedirectConfig`, `BrowserLauncher`;
 * - Task 4: `ExternalActions`, `FileStore`.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object IosBindings {

    /** Временная in-memory заглушка до Task 2 (`NSUserDefaults`). */
    @Provides
    @SingleIn(AppScope::class)
    fun settingsStore(): SettingsStore = object : SettingsStore {
        private val files = mutableMapOf<String, MutableMap<String, Any>>()

        private fun bucket(name: String): MutableMap<String, Any> =
            files.getOrPut(name) { mutableMapOf() }

        override fun getString(file: String, key: String): String? =
            files[file]?.get(key) as? String

        override fun putString(file: String, key: String, value: String, sync: Boolean) {
            bucket(file)[key] = value
        }

        override fun getInt(file: String, key: String, default: Int): Int =
            files[file]?.get(key) as? Int ?: default

        override fun putInt(file: String, key: String, value: Int, sync: Boolean) {
            bucket(file)[key] = value
        }

        override fun getLong(file: String, key: String, default: Long): Long =
            files[file]?.get(key) as? Long ?: default

        override fun putLong(file: String, key: String, value: Long, sync: Boolean) {
            bucket(file)[key] = value
        }

        override fun getBoolean(file: String, key: String, default: Boolean): Boolean =
            files[file]?.get(key) as? Boolean ?: default

        override fun putBoolean(file: String, key: String, value: Boolean, sync: Boolean) {
            bucket(file)[key] = value
        }

        override fun remove(file: String, key: String, sync: Boolean) {
            files[file]?.remove(key)
        }

        override fun clear(file: String, sync: Boolean) {
            files.remove(file)
        }
    }

    /** Временная заглушка до Task 2: шифрование не выполняется, расшифровать нечего. */
    @Provides
    @SingleIn(AppScope::class)
    fun secretCipher(): SecretCipher = object : SecretCipher {
        override fun encrypt(alias: String, plain: String): String = plain

        override fun decrypt(alias: String, encoded: String): String? = null

        override fun dropKey(alias: String) = Unit
    }

    /** Временная заглушка до Task 2: настоящие SHA-256 и случайные байты появятся позже. */
    @Provides
    @SingleIn(AppScope::class)
    fun crypto(): Crypto = object : Crypto {
        override fun sha256(input: ByteArray): ByteArray = ByteArray(32)

        override fun base64UrlNoPad(bytes: ByteArray): String =
            ByteString.of(*bytes).base64Url().trimEnd('=')

        override fun randomBytes(size: Int): ByteArray = ByteArray(size)
    }

    /** Временная заглушка до Task 2 (`UIDevice`). */
    @Provides
    @SingleIn(AppScope::class)
    fun deviceInfo(): DeviceInfo = object : DeviceInfo {
        override val name: String = "iPhone"
    }

    /** Временная заглушка до Task 2 (`NSLog`): печатает в stdout. */
    @Provides
    @SingleIn(AppScope::class)
    fun logger(): Logger = object : Logger {
        override fun debug(tag: String, message: String) {
            println("D/$tag: $message")
        }

        override fun warn(tag: String, message: String, throwable: Throwable?) {
            println("W/$tag: $message")
            throwable?.let { println(it.stackTraceToString()) }
        }

        override fun error(tag: String, message: String, throwable: Throwable?) {
            println("E/$tag: $message")
            throwable?.let { println(it.stackTraceToString()) }
        }
    }

    /** Временная заглушка до Task 2 (`UIAccessibility.isReduceMotionEnabled`): анимации включены. */
    @Provides
    @SingleIn(AppScope::class)
    fun motionScale(): MotionScale = object : MotionScale {
        override val reducedMotion: Boolean = false
    }

    /** Временная заглушка до Task 2 (`NSDateFormatter`/`NSByteCountFormatter`): пустые строки. */
    @Provides
    @SingleIn(AppScope::class)
    fun platformFormatters(): PlatformFormatters = object : PlatformFormatters {
        override val localeTag: String = "en"

        override fun timeOfDay(moment: Instant, zoneId: String, localeTag: String): String = ""

        override fun fullDate(moment: Instant, zoneId: String, localeTag: String): String = ""

        override fun dayAndMonth(moment: Instant, zoneId: String, localeTag: String): String = ""

        override fun fileSize(bytes: Long): String = ""
    }

    /** Временная заглушка до Task 2: системный язык не читается, выбор не сохраняется. */
    @Provides
    @SingleIn(AppScope::class)
    fun localeProvider(): LocaleProvider = object : LocaleProvider {
        private val selectedFlow = MutableStateFlow<String?>(null)

        override val preferredTag: String = "en"

        override val systemTags: List<String> = listOf("en")

        override val selected: StateFlow<String?> = selectedFlow.asStateFlow()

        override fun choose(tag: String?): Boolean = false

        override fun sync() = Unit
    }

    /** Временная заглушка до Task 2 (`NWPathMonitor`): событий о возврате сети нет. */
    @Provides
    @SingleIn(AppScope::class)
    fun networkMonitor(): NetworkMonitor = object : NetworkMonitor {
        override val becameAvailable: SharedFlow<Unit> = MutableSharedFlow()
    }

    /** Временная заглушка до Task 2 (`ktor-client-darwin`). */
    @Provides
    @SingleIn(AppScope::class)
    fun httpEngine(): HttpEngine = HttpEngine {
        error("iOS HTTP engine not implemented")
    }

    /** Временная заглушка до Task 2: пушей на iOS v1 нет (`PlatformCapabilities.Ios.push = false`). */
    @Provides
    @SingleIn(AppScope::class)
    fun pushTransport(): PushTransport = object : PushTransport {
        override val configured: Boolean = false

        override fun start(
            onMessage: (PushMessage) -> Unit,
            onToken: (provider: String, token: String) -> Unit,
        ) = Unit

        override suspend fun tokens(): Map<String, String> = emptyMap()

        override suspend fun dropTokens(tokens: Map<String, String>) = Unit
    }

    /** Временная заглушка до Task 2: пушей на iOS v1 нет, показывать нечего. */
    @Provides
    @SingleIn(AppScope::class)
    fun notificationPresenter(): NotificationPresenter = object : NotificationPresenter {
        override suspend fun ensureChannel() = Unit

        override suspend fun show(message: PushMessage) = Unit

        override fun cancel(sessionId: String) = Unit

        override fun cancelAll() = Unit

        override fun areNotificationsEnabled(): Boolean = true
    }

    /** Временная заглушка до Task 3 (`ASWebAuthenticationSession`). */
    @Provides
    @SingleIn(AppScope::class)
    fun browserLauncher(): BrowserLauncher = object : BrowserLauncher {
        override suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean =
            false
    }

    /** Временная заглушка до Task 4 (`UIActivityViewController`/QuickLook). */
    @Provides
    @SingleIn(AppScope::class)
    fun externalActions(): ExternalActions = object : ExternalActions {
        override val clipboardConfirmsItself: Boolean = false

        override suspend fun copyText(text: String) = Unit

        override suspend fun shareText(text: String) = Unit

        override suspend fun openUrl(url: String): Boolean = false

        override suspend fun openFile(file: CachedFile, mime: String?) = Unit

        override suspend fun shareFile(file: CachedFile, mime: String?) = Unit
    }

    /** Временная заглушка до Task 4 (`IosFileStore`): кэш и сохранение не реализованы. */
    @Provides
    @SingleIn(AppScope::class)
    fun fileStore(): FileStore = object : FileStore {
        override suspend fun cache(file: RemoteFile): CachedFile =
            throw NotImplementedError("iOS FileStore.cache not implemented")

        override suspend fun save(file: RemoteFile): SavedTo =
            throw NotImplementedError("iOS FileStore.save not implemented")

        override fun clear() = Unit
    }

    /** Временная заглушка до Task 3: возврат браузерного входа пока не принимается. */
    @Provides
    @SingleIn(AppScope::class)
    fun oauthRedirectConfig(): OAuthRedirectConfig = object : OAuthRedirectConfig {
        override suspend fun openRound(): String = AuthConfig.schemeRedirect

        override fun closeRound() = Unit

        override val callbacks: Flow<String> = emptyFlow()

        override val acceptsLoopbackRedirects: Boolean = false
    }

    /** Временные prod-константы до Task 2 (`IosBuildInfo`). */
    @Provides
    @SingleIn(AppScope::class)
    fun appConfig(): AppConfig = AppConfig(
        debug = false,
        apiOrigin = "https://api.agimate.io",
        siteOrigin = "https://www.agimate.io",
        allowOriginOverride = false,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = "1.0.0",
    )

    /** Временная заглушка до Task 2: realtime-транспорт поверх `centrifuge-swift` ещё не собран. */
    @Provides
    @SingleIn(AppScope::class)
    fun realtimeTransportFactory(): RealtimeTransportFactory = RealtimeTransportFactory {
        error("iOS realtime not implemented")
    }

    /** Временная заглушка до Task 2: приложение считается видимым всегда. */
    @Provides
    @SingleIn(AppScope::class)
    fun appVisibility(): AppVisibility = object : AppVisibility {
        override val visible: Boolean = true
    }
}
