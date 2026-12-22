package ru.agimate.mobile.core.views

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ViewBridgeCodecTest {

    @Test
    fun `valid hello and rpc parse while wrong token or malformed is ignored`() {
        assertEquals(
            ViewBridgeIncoming.Hello,
            parseViewBridgeEnvelope("""{"type":"hello","token":"t"}""", "t"),
        )
        val rpc = parseViewBridgeEnvelope("""{"type":"rpc","token":"t","message":{"id":1}}""", "t")
        assertIs<ViewBridgeIncoming.Rpc>(rpc)
        assertEquals(1, rpc.message["id"]?.jsonPrimitive?.int)
        assertEquals(
            ViewBridgeIncoming.Ignore,
            parseViewBridgeEnvelope("""{"type":"rpc","token":"x","message":{}}""", "t"),
        )
        assertEquals(ViewBridgeIncoming.Ignore, parseViewBridgeEnvelope("not json", "t"))
        assertEquals(
            ViewBridgeIncoming.Ignore,
            parseViewBridgeEnvelope("""{"type":"hello","token":1}""", "t"),
        )
        assertEquals(
            ViewBridgeIncoming.Ignore,
            parseViewBridgeEnvelope("""{"type":"rpc","token":"t","message":[]}""", "t"),
        )
        assertEquals(
            ViewBridgeIncoming.Ignore,
            parseViewBridgeEnvelope("""{"type":1,"token":"t"}""", "t"),
        )
    }

    @Test
    fun `rpc envelope encodes type and message`() {
        val encoded = encodeViewBridgeRpc(buildJsonObject { put("id", "1") })
        assertEquals("""{"type":"rpc","message":{"id":"1"}}""", encoded)
    }

    @Test
    fun `js string literal escapes quotes newlines separators and angle brackets`() {
        val literal = jsStringLiteral("a\"b'c\\d\ne\u2028<&>")
        assertEquals("\"a\\\"b\\u0027c\\\\d\\ne\\u2028\\u003c\\u0026\\u003e\"", literal)
    }

    @Test
    fun `js string literal escapes carriage return tab and crlf`() {
        assertEquals("\"a\\r\\n\\tb\"", jsStringLiteral("a\r\n\tb"))
    }
}
