@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.platform

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGRectGetMidX
import platform.CoreGraphics.CGRectGetMidY
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSThread
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * Поиск верхнего окна и показ контроллеров поверх текущего экрана.
 *
 * UIKit требует, чтобы `presentViewController` вызывался с главного потока, а общий код и
 * `IosExternalActions` зовут показ из корутин на любом диспетчере. Поэтому весь показ идёт
 * через [runOnMain]: с главного потока — сразу, с другого — через главную очередь.
 */

/** Key window активной сцены (или первое её окно) — поверх него и показываем системные экраны. */
internal fun keyWindow(): UIWindow? {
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
    for (scene in scenes) {
        if (scene is UIWindowScene) {
            val windows: List<*> = scene.windows
            for (window in windows) {
                if (window is UIWindow) return window
            }
        }
    }
    val delegateWindow = application.delegate?.window
    if (delegateWindow != null) return delegateWindow
    for (window in application.windows) {
        if (window is UIWindow) return window
    }
    return null
}

/** Контроллер, на котором сейчас открыт экран: идём по цепочке `presentedViewController` до конца. */
internal fun topViewController(): UIViewController? {
    var current = keyWindow()?.rootViewController ?: return null
    while (true) {
        current = current.presentedViewController ?: return current
    }
}

/** Показать контроллер поверх текущего экрана; если вызвали не с main — уходит на главную очередь. */
internal fun presentOnTop(viewController: UIViewController) {
    runOnMain {
        topViewController()?.presentViewController(viewController, animated = true, completion = null)
    }
}

/** Выполнить блок на главном потоке: UIKit не прощает вызовов с фоновых очередей. */
internal fun runOnMain(block: () -> Unit) {
    if (NSThread.isMainThread) {
        block()
    } else {
        dispatch_async(dispatch_get_main_queue()) { block() }
    }
}

/**
 * Показать системный share sheet (`UIActivityViewController`) с переданными элементами.
 *
 * На iPad `UIActivityViewController` презентуется поповером, и без `sourceView`/`sourceRect` UIKit
 * падает исключением «popoverPresentationController has no sourceView». Поэтому якорь задаётся
 * по центру экрана-презентера; `onIpad` позволяет подменить его (например, привязать к кнопке).
 */
internal fun presentActivityItems(
    items: List<Any>,
    onIpad: (UIActivityViewController, UIViewController) -> Unit = { controller, presenter ->
        controller.popoverPresentationController?.apply {
            sourceView = presenter.view
            val bounds = presenter.view.bounds
            sourceRect = CGRectMake(
                x = CGRectGetMidX(bounds),
                y = CGRectGetMidY(bounds),
                width = 0.0,
                height = 0.0,
            )
        }
    },
) {
    runOnMain {
        val presenter = topViewController() ?: return@runOnMain
        val controller = UIActivityViewController(
            activityItems = items,
            applicationActivities = null,
        )
        if (controller.popoverPresentationController != null) onIpad(controller, presenter)
        presenter.presentViewController(controller, animated = true, completion = null)
    }
}
