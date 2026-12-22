package ru.agimate.mobile.core.auth

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.AuthenticationServices.ASWebAuthenticationSessionErrorCodeCanceledLogin
import platform.Foundation.NSError
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.NSObject
import ru.agimate.mobile.core.platform.runOnMain

/**
 * Системная сессия входа через провайдера на iOS поверх `ASWebAuthenticationSession`.
 *
 * Берём именно `ASWebAuthenticationSession`, а не `SFSafariViewController` или `WKWebView`:
 * сессия делит cookie-сессию Safari (как Custom Tabs на Android), перехватывает возврат на
 * `agimate://auth` только этим приложением и открывается системным auth-браузером, который
 * провайдеры не блокируют как встроенный User-Agent.
 *
 * `start` обязан вызываться с main-потока (координатор переходит туда сам); защитная проверка
 * `NSThread.isMainThread` возвращает `false`, а не роняет процесс. Сессия удерживается в свойстве
 * до completion и освобождается после него.
 *
 * Провайдер контекста вынесен в отдельный `NSObject`-класс: Kotlin/Native не разрешает одному
 * классу наследовать Objective-C-класс/протокол и реализовывать Kotlin-интерфейс
 * [IosAuthSession] одновременно.
 */
class IosWebAuthSession : IosAuthSession {

    private val lock = SynchronizedObject()
    private var session: ASWebAuthenticationSession? = null
    private var onComplete: ((IosAuthSessionOutcome) -> Unit)? = null
    private var cancelRequested: Boolean = false
    private var contextProvider: PresentationContextProvider? = null

    override fun start(
        url: String,
        callbackScheme: String,
        onComplete: (IosAuthSessionOutcome) -> Unit,
    ): Boolean {
        if (!NSThread.isMainThread) return false
        val anchor = keyWindow() ?: return false
        val nsUrl = NSURL.URLWithString(url) ?: return false
        if (synchronized(lock) { session != null }) return false

        lateinit var created: ASWebAuthenticationSession
        val webSession = ASWebAuthenticationSession(
            uRL = nsUrl,
            callbackURLScheme = callbackScheme,
        ) { callbackURL, error ->
            complete(created, outcomeOf(callbackURL, error))
        }
        created = webSession
        val anchorProvider = PresentationContextProvider(anchor)
        contextProvider = anchorProvider
        webSession.presentationContextProvider = anchorProvider
        // Делит cookie-сессию Safari, как Custom Tabs на Android: провайдеры видят знакомый
        // браузер и не требуют повторного входа. Ephemeral можно включить позже, если понадобится
        // изолированная сессия без общих cookie.
        webSession.prefersEphemeralWebBrowserSession = false

        val installed = synchronized(lock) {
            if (session != null) {
                false
            } else {
                session = webSession
                this.onComplete = onComplete
                cancelRequested = false
                true
            }
        }
        if (!installed) return false

        val started = webSession.start()
        if (!started) {
            synchronized(lock) {
                if (session === webSession) {
                    session = null
                    this.onComplete = null
                    cancelRequested = false
                    contextProvider = null
                }
            }
        }
        return started
    }

    override fun cancel() {
        val target = synchronized(lock) {
            val current = session
            if (current == null || cancelRequested) {
                null
            } else {
                cancelRequested = true
                current
            }
        } ?: return
        // `cancel()` приходит и с ApplicationScope/Default (закрытие круга из AuthRepository),
        // а ASWebAuthenticationSession требует main-поток.
        runOnMain { target.cancel() }
    }

    private fun complete(webSession: ASWebAuthenticationSession, outcome: IosAuthSessionOutcome) {
        val callback = synchronized(lock) {
            if (session !== webSession) {
                null
            } else {
                session = null
                cancelRequested = false
                contextProvider = null
                val pending = onComplete
                onComplete = null
                pending
            }
        }
        callback?.invoke(outcome)
    }

    private fun outcomeOf(callbackURL: NSURL?, error: NSError?): IosAuthSessionOutcome {
        if (callbackURL != null) {
            val url = callbackURL.absoluteString.orEmpty()
            return if (url.isEmpty()) {
                IosAuthSessionOutcome.Failed("empty callback URL")
            } else {
                IosAuthSessionOutcome.Callback(url)
            }
        }
        if (error != null) {
            return if (error.code == ASWebAuthenticationSessionErrorCodeCanceledLogin) {
                IosAuthSessionOutcome.Cancelled
            } else {
                IosAuthSessionOutcome.Failed(error.localizedDescription)
            }
        }
        return IosAuthSessionOutcome.Failed("missing callback URL and error")
    }

    /**
     * Окно для показа системной сессии: key window активной сцены, иначе окно делегата
     * приложения или первое доступное окно. `null` — показывать сессию не в чем, `start`
     * возвращает `false`.
     */
    private fun keyWindow(): UIWindow? {
        val application = UIApplication.sharedApplication
        val scenes = application.connectedScenes
        for (scene in scenes) {
            if (scene is UIWindowScene) {
                val key = scene.keyWindow
                if (key != null) return key
            }
        }
        for (scene in scenes) {
            if (scene is UIWindowScene) {
                val windows: List<*> = scene.windows
                for (window in windows) {
                    if (window is UIWindow && window.keyWindow) return window
                }
            }
        }
        val delegateWindow = application.delegate?.window
        if (delegateWindow != null) return delegateWindow
        val applicationKeyWindow = application.keyWindow
        if (applicationKeyWindow != null) return applicationKeyWindow
        for (window in application.windows) {
            if (window is UIWindow) return window
        }
        return null
    }

    private class PresentationContextProvider(
        private val window: UIWindow,
    ) : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
        override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): UIWindow =
            window
    }
}
