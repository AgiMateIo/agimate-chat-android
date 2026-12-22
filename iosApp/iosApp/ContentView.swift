import SwiftUI
import UIKit
import Shared

/// Корень Compose: контроллер создаётся один раз на время жизни SwiftUI-представления и получает
/// тот же `AppHost`, что и вся оболочка.
struct ComposeView: UIViewControllerRepresentable {
    let host: AppHost

    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(host: host)
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
