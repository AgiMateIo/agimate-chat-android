package ru.agimate.mobile.app

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/**
 * Точка входа Compose для Swift-оболочки: контроллер создаётся один раз в `ContentView` и живёт
 * столько же, сколько приложение, как и переданный в него [host].
 */
fun MainViewController(host: AppHost): UIViewController = ComposeUIViewController {
    host.App()
}
