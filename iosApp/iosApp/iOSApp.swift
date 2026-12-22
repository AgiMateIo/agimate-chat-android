import SwiftUI
import Shared

@main
struct iOSApp: App {
    @StateObject private var model = AppModel()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ComposeView(host: model.host)
                .onAppear { model.appeared() }
                .onOpenURL { url in model.open(url: url) }
        }
        // Deployment target 16.0: однопараметрическая версия onChange доступна с iOS 14,
        // форма с двумя параметрами — только с iOS 17.
        .onChange(of: scenePhase) { phase in model.scene(phase) }
    }
}
