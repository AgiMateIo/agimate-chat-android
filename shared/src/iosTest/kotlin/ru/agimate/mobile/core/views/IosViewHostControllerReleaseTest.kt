package ru.agimate.mobile.core.views

import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import platform.Foundation.NSThread
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Release не должен трогать обработчик схемы у `WKWebViewConfiguration`: повторный
 * `setURLSchemeHandler` с тем же именем (даже с `null`) бросает ObjC-исключение и роняет процесс.
 * Тест создаёт настоящий контроллер с `WKWebView` и дважды зовёт `release()`.
 */
class IosViewHostControllerReleaseTest {

    @Test
    fun `release twice is safe`() {
        assertTrue(NSThread.isMainThread, "WKWebView создаётся только на главном потоке")
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val controller = IosViewHostController(
            template = "<html><script>var t = \"__TOKEN__\";</script></html>",
            content = "<html><body>page</body></html>",
            policy = ViewCsp.policy(null),
            hostContext = ViewHostContext("light", "en", emptyMap()),
            background = Color.Black,
            onCallTool = { _, _ -> JsonObject(emptyMap()) },
            onOpenLink = { null },
            onRendererGone = {},
            scope = scope,
        )
        try {
            controller.release()
            controller.release()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `start after release is ignored`() {
        assertTrue(NSThread.isMainThread, "WKWebView создаётся только на главном потоке")
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val controller = IosViewHostController(
            template = "<html><script>var t = \"__TOKEN__\";</script></html>",
            content = "<html><body>page</body></html>",
            policy = ViewCsp.policy(null),
            hostContext = ViewHostContext("light", "en", emptyMap()),
            background = Color.Black,
            onCallTool = { _, _ -> JsonObject(emptyMap()) },
            onOpenLink = { null },
            onRendererGone = {},
            scope = scope,
        )
        try {
            controller.release()
            controller.start()
            controller.release()
        } finally {
            scope.cancel()
        }
    }
}
