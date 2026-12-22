package ru.agimate.mobile.core.views

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosViewBridgeTest {

    @Test
    fun `hello and rpc with valid token invoke callbacks`() {
        val hellos = mutableListOf<Unit>()
        val rpcs = mutableListOf<JsonObject>()
        val bridge = IosViewBridge(
            token = "t",
            onHello = { hellos += Unit },
            onRpc = { rpcs += it },
        )
        bridge.handle("""{"type":"hello","token":"t"}""")
        bridge.handle("""{"type":"rpc","token":"t","message":{"id":1}}""")

        assertEquals(1, hellos.size)
        assertEquals(1, rpcs.size)
        assertEquals(1, rpcs.single()["id"]?.jsonPrimitive?.int)
    }

    @Test
    fun `wrong token malformed json and unknown type are ignored`() {
        val calls = mutableListOf<String>()
        val bridge = IosViewBridge(
            token = "t",
            onHello = { calls += "hello" },
            onRpc = { calls += "rpc" },
        )
        bridge.handle("""{"type":"hello","token":"x"}""")
        bridge.handle("""{"type":"rpc","token":"x","message":{}}""")
        bridge.handle("not json")
        bridge.handle("""{"type":"hello","token":1}""")
        bridge.handle("""{"type":"other","token":"t","message":{}}""")
        bridge.handle("""{"type":"rpc","token":"t","message":42}""")
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `rpc envelope and js literal keep script payloads safe`() {
        val message = buildJsonObject {
            put("text", "quote \" single ' slash \\ newline \n script </script> amp &")
        }
        val envelope = encodeViewBridgeRpc(message)
        assertTrue(envelope.startsWith("""{"type":"rpc","message":"""))
        val literal = jsStringLiteral(envelope)
        val script = "window.__agimateHostReceive($literal)"
        assertTrue(script.startsWith("window.__agimateHostReceive(\""))
        assertTrue(script.endsWith("\")"))
        assertFalse(literal.contains("\n"))
        assertFalse(literal.contains("</script>"))
        assertFalse(script.contains("</script>"))
        // Кавычка внутри конверта экранирована, поэтому литерал не рвётся на `{"type"...`.
        val inner = literal.drop(1).dropLast(1)
        var index = 0
        var hasUnescapedQuote = false
        while (index < inner.length) {
            val ch = inner[index]
            if (ch == '\\') {
                index += 2
                continue
            }
            if (ch == '"') {
                hasUnescapedQuote = true
                break
            }
            index += 1
        }
        assertFalse(hasUnescapedQuote)
    }

    @Test
    fun `message guard accepts only exact origin main frame name and string body`() {
        assertEquals(
            "{}",
            allowedIosViewMessage("AgimateHost", true, "agimateview", "views", "{}"),
        )
        assertNull(allowedIosViewMessage("AgimateHost", true, "agimateview", "views.evil", "{}"))
        assertNull(allowedIosViewMessage("AgimateHost", true, "https", "views", "{}"))
        assertNull(allowedIosViewMessage("AgimateHost", false, "agimateview", "views", "{}"))
        assertNull(allowedIosViewMessage("Other", true, "agimateview", "views", "{}"))
        assertNull(allowedIosViewMessage(null, true, "agimateview", "views", "{}"))
        assertNull(allowedIosViewMessage("AgimateHost", true, null, null, "{}"))
        assertNull(allowedIosViewMessage("AgimateHost", true, "agimateview", "views", 42))
        assertNull(allowedIosViewMessage("AgimateHost", true, "agimateview", "views", null))
    }
}
