package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Допуск сообщения JS-моста desktop-хоста: только главный фрейм обёртки с точным origin
 * `agimateview://views` и строковым телом. Проверка чистая, без CEF.
 */
class DesktopViewBridgeTest {

    @Test
    fun `bridge accepts only main frame at exact wrapper origin with string body`() {
        assertEquals("{}", allowedDesktopViewMessage(true, "agimateview://views/host.html", "{}"))
        assertNull(allowedDesktopViewMessage(false, "agimateview://views/host.html", "{}"))
        assertNull(allowedDesktopViewMessage(true, "agimateview://views.evil/host.html", "{}"))
        assertNull(allowedDesktopViewMessage(true, "https://views/host.html", "{}"))
        assertNull(allowedDesktopViewMessage(true, "agimateview://views/host.html", 42))
        assertNull(allowedDesktopViewMessage(true, null, "{}"))
        assertNull(allowedDesktopViewMessage(true, "agimateview://views/host.html", null))
    }

    @Test
    fun `wrapper origin rejects userinfo explicit port and malformed urls`() {
        listOf(
            "agimateview://views@evil/host.html",
            "agimateview://views.evil@views/host.html",
            "agimateview://views:8443/host.html",
            "agimateview:views/host.html",
            "agimateview://views/host.html extra",
            "",
        ).forEach { url ->
            assertNull(allowedDesktopViewMessage(true, url, "{}"), "url=$url")
        }
    }

    @Test
    fun `bridge passes only envelopes with the instance token to callbacks`() {
        var hellos = 0
        val rpc = mutableListOf<JsonObject>()
        val bridge = DesktopViewBridge(
            token = "instance-token",
            onHello = { hellos++ },
            onRpc = { rpc += it },
        )

        bridge.handle("""{"type":"hello","token":"instance-token"}""")
        bridge.handle("""{"type":"rpc","token":"instance-token","message":{"method":"tools/call"}}""")
        bridge.handle("""{"type":"rpc","token":"other-token","message":{"method":"tools/call"}}""")
        bridge.handle("not json")

        assertEquals(1, hellos)
        assertEquals(1, rpc.size)
        assertEquals(
            JsonObject(mapOf("method" to JsonPrimitive("tools/call"))),
            rpc.single(),
        )
    }
}
