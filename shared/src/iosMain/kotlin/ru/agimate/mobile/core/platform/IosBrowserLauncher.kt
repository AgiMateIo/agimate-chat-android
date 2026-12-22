package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import ru.agimate.mobile.core.auth.IosOAuthCoordinator
import ru.agimate.mobile.core.auth.isIosOAuthUrl
import ru.agimate.mobile.core.network.OriginProvider

/**
 * iOS-реализация [BrowserLauncher]: провайдерский вход идёт в системную
 * `ASWebAuthenticationSession`, всё остальное — в системный браузер через [IosUrlOpener].
 *
 * Адрес сначала проверяется [isSafeWebUrl]: `http` разрешает только dev-конфиг с
 * `allowOriginOverride`, остальные пропускают лишь `https`. Затем [isIosOAuthUrl] сверяет, что
 * это адрес старта OAuth2 строго на текущем user API ([OriginProvider.userBase]) с точным
 * `redirect_to=agimate://auth`; только такой адрес вооружает auth-сессию. Остальные ссылки
 * (планы, ссылки из вью, чужой origin) открываются обычным браузером и не могут подсунуть
 * приложению колбэк.
 *
 * Цвета панели на iOS не используются: обычные ссылки открывает системный браузер, а у
 * `ASWebAuthenticationSession` своей панели нет; параметры оставлены для контракта.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosBrowserLauncher @Inject constructor(
    private val config: AppConfig,
    private val origins: OriginProvider,
    private val coordinator: IosOAuthCoordinator,
    private val urlOpener: IosUrlOpener,
) : BrowserLauncher {
    override suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean {
        if (!isSafeWebUrl(url, allowInsecure = config.allowOriginOverride)) return false
        val userBase = origins.userBase
        if (isIosOAuthUrl(url, config.allowOriginOverride, userBase)) {
            return coordinator.startAuth(url, userBase)
        }
        return urlOpener.open(url)
    }
}

/** Открыть обычный веб-адрес в системном браузере iOS; `false` — открыть не удалось. */
fun interface IosUrlOpener {
    suspend fun open(url: String): Boolean
}

/**
 * Открывает адрес через `UIApplication.openURL` на main-потоке: вызывающий может звать из
 * корневой области приложения на другом диспетчере, а UIKit требует main.
 */
class UiApplicationUrlOpener : IosUrlOpener {
    override suspend fun open(url: String): Boolean {
        val target = NSURL.URLWithString(url) ?: return false
        return try {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { continuation ->
                    UIApplication.sharedApplication.openURL(
                        target,
                        options = emptyMap<Any?, Any>(),
                        completionHandler = { success ->
                            if (continuation.isActive) continuation.resume(success)
                        },
                    )
                }
            }
        } catch (_: CancellationException) {
            false
        } catch (_: Throwable) {
            false
        }
    }
}
