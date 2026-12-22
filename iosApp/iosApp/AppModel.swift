import Foundation
import SwiftUI
import Shared

/**
 * Состояние SwiftUI-оболочки: владеет платформенными зависимостями и живёт столько же,
 * сколько приложение.
 *
 * Жизненный цикл передаётся в общий код как на Android: `onAppResumed` вызывается при первом
 * запуске (через `appeared()` из `onAppear`, не полагаясь на `onChange`, который может не
 * донести первый `.active`) и при возврате из background, но не на `inactive→active` вокруг
 * системных sheet (`ASWebAuthenticationSession`, share sheet): иначе общий контроллер сбросил бы
 * висящий `WaitingForBrowser` раньше, чем придёт колбэк входа.
 */
final class AppModel: ObservableObject {
    let deps: IosPlatformDeps
    let host: AppHost
    private var started = false
    private var wasBackground = false

    init() {
        let factory = SwiftCentrifugeRealtimeFactory()
        deps = IosPlatformDepsKt.iosPlatformDeps(realtimeBridgeFactory: factory)
        host = AppHost(deps: deps)
    }

    /// Первый `.active` может не прийти в `onChange` — явно приводим его из `onAppear`.
    func appeared() {
        scene(.active)
    }

    func scene(_ phase: ScenePhase) {
        switch phase {
        case .active:
            deps.visibility.visible = true
            if !started {
                started = true
                host.onAppResumed()
            } else if wasBackground {
                wasBackground = false
                host.onAppResumed()
            }
        case .background:
            wasBackground = true
            deps.visibility.visible = false
        case .inactive:
            deps.visibility.visible = false
        @unknown default:
            break
        }
    }

    func open(url: URL) {
        // Auth-колбэк приходит completion'ом ASWebAuthenticationSession в IosOAuthCoordinator;
        // `agimate://auth` из onOpenURL (чужая ссылка/posting) не должен обходить сессию и
        // трогать её круг. Других deep links в iOS v1 нет (appLink=false), поэтому игнорируем.
        if url.scheme?.lowercased() == "agimate" { return }
        host.onDeepLink(url: url.absoluteString)
    }
}
