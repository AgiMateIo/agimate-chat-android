package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@OptIn(ExperimentalCoroutinesApi::class)
class ViewHostSessionTest {

    private val ready = buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", "ui/notifications/initialized")
    }

    private fun rpc(id: Int, method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }

    private fun TestScope.session(
        sent: MutableList<JsonObject>,
        onCallTool: suspend (String, JsonObject) -> JsonObject = { _, _ -> error("unused") },
        onOpenLink: suspend (String) -> String? = { null },
        toolErrorText: suspend (Throwable) -> String = { "error" },
        onResize: (Double) -> Unit = {},
        toolCall: ViewCallData? = null,
    ): ViewHostSession = ViewHostSession(
        hostContext = ViewHostContext("dark", "ru", emptyMap()),
        scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
        send = { sent += it },
        onCallTool = onCallTool,
        onOpenLink = onOpenLink,
        toolErrorText = toolErrorText,
        onResize = onResize,
        toolCall = toolCall,
    )

    @Test
    fun `ready sends tool-input once after 100 ms and result only on change`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val input = buildJsonObject { put("a", 1) }
        val result = buildJsonObject { put("ok", true) }
        val session = session(
            sent = sent,
            toolCall = ViewCallData(input, null),
        )
        session.onMessage(ready)
        advanceTimeBy(99)
        assertTrue(sent.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("ui/notifications/tool-input"), sent.map { it["method"]?.jsonPrimitive?.content })
        session.updateToolCall(ViewCallData(input, result))
        assertEquals(
            listOf("ui/notifications/tool-input", "ui/notifications/tool-result"),
            sent.map { it["method"]?.jsonPrimitive?.content },
        )
        session.updateToolCall(ViewCallData(input, result))
        assertEquals(2, sent.size)
        session.release()
    }

    @Test
    fun `link replies are serialized in request order`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val firstGate = CompletableDeferred<Unit>()
        var links = 0
        val session = session(
            sent = sent,
            onOpenLink = { url ->
                links++
                if (url.endsWith("/1")) {
                    firstGate.await()
                    null
                } else {
                    null
                }
            },
        )
        session.onMessage(rpc(1, "ui/open-link", buildJsonObject { put("url", "https://a.test/1") }))
        session.onMessage(rpc(2, "ui/open-link", buildJsonObject { put("url", "https://a.test/2") }))
        runCurrent()
        assertEquals(1, links)
        firstGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, links)
        assertEquals(listOf(1, 2), sent.map { it["id"]?.jsonPrimitive?.int })
        session.release()
    }

    @Test
    fun `ping and initialize reply with the same id`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val session = session(sent)
        session.onMessage(rpc(1, "ping"))
        session.onMessage(
            rpc(2, "ui/initialize", buildJsonObject { put("protocolVersion", "2025-06-18") }),
        )
        assertEquals(listOf(1, 2), sent.map { it["id"]?.jsonPrimitive?.int })
        val ping = sent[0]["result"]?.jsonObject
        assertNotNull(ping)
        assertTrue(ping.isEmpty())
        val initialize = sent[1]["result"]?.jsonObject
        assertEquals("2025-06-18", initialize?.get("protocolVersion")?.jsonPrimitive?.content)
        session.release()
    }

    @Test
    fun `unknown method replies with method not found`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val session = session(sent)
        session.onMessage(rpc(3, "tools/unknown"))
        val error = sent.single()["error"]?.jsonObject
        assertEquals(ViewProtocol.METHOD_NOT_FOUND, error?.get("code")?.jsonPrimitive?.int)
        assertEquals(3, sent.single()["id"]?.jsonPrimitive?.int)
        session.release()
    }

    @Test
    fun `tool call succeeds with its own id`() = runTest {
        val sent = mutableListOf<JsonObject>()
        var calledName: String? = null
        var calledArgs: JsonObject? = null
        val session = session(
            sent = sent,
            onCallTool = { name, arguments ->
                calledName = name
                calledArgs = arguments
                buildJsonObject { put("echo", arguments["x"]?.jsonPrimitive?.int ?: 0) }
            },
        )
        session.onMessage(
            rpc(
                4,
                "tools/call",
                buildJsonObject {
                    put("name", "echo")
                    put("arguments", buildJsonObject { put("x", 7) })
                },
            ),
        )
        advanceUntilIdle()
        assertEquals("echo", calledName)
        assertEquals(7, calledArgs?.get("x")?.jsonPrimitive?.int)
        val reply = sent.single()
        assertEquals(4, reply["id"]?.jsonPrimitive?.int)
        assertEquals(7, reply["result"]?.jsonObject?.get("echo")?.jsonPrimitive?.int)
        session.release()
    }

    @Test
    fun `tool call failure replies with internal error and tool error text`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val session = session(
            sent = sent,
            onCallTool = { _, _ -> error("boom") },
            toolErrorText = { error -> "failed: ${error.message}" },
        )
        session.onMessage(
            rpc(5, "tools/call", buildJsonObject { put("name", "echo") }),
        )
        advanceUntilIdle()
        val error = sent.single()["error"]?.jsonObject
        assertEquals(ViewProtocol.INTERNAL_ERROR, error?.get("code")?.jsonPrimitive?.int)
        assertEquals("failed: boom", error?.get("message")?.jsonPrimitive?.content)
        session.release()
    }

    @Test
    fun `cancelled tool call sends no reply`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val session = session(
            sent = sent,
            onCallTool = { _, _ -> throw CancellationException("cancelled") },
        )
        session.onMessage(rpc(6, "tools/call", buildJsonObject { put("name", "echo") }))
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
        session.release()
    }

    @Test
    fun `open link failure replies with error text`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val session = session(
            sent = sent,
            onOpenLink = { "Unable to open" },
        )
        session.onMessage(rpc(7, "ui/open-link", buildJsonObject { put("url", "https://a.test/1") }))
        advanceUntilIdle()
        val reply = sent.single()
        assertEquals(7, reply["id"]?.jsonPrimitive?.int)
        val error = reply["error"]?.jsonObject
        assertEquals(ViewProtocol.INTERNAL_ERROR, error?.get("code")?.jsonPrimitive?.int)
        assertEquals("Unable to open", error?.get("message")?.jsonPrimitive?.content)
        session.release()
    }

    @Test
    fun `update tool call before ready sends latest data after delay`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val input = buildJsonObject { put("a", 1) }
        val result = buildJsonObject { put("ok", true) }
        val session = session(sent)
        session.updateToolCall(ViewCallData(input, result))
        session.onMessage(ready)
        advanceTimeBy(99)
        assertTrue(sent.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(
            listOf("ui/notifications/tool-input", "ui/notifications/tool-result"),
            sent.map { it["method"]?.jsonPrimitive?.content },
        )
        session.release()
    }

    @Test
    fun `resize is delivered to callback and notifications need no reply`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val heights = mutableListOf<Double>()
        val session = session(sent, onResize = { heights += it })
        session.onMessage(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "ui/notifications/size-changed")
                put("params", buildJsonObject { put("height", 240.5) })
            },
        )
        session.onMessage(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "ui/notifications/unknown")
            },
        )
        assertEquals(listOf(240.5), heights)
        assertTrue(sent.isEmpty())
        session.release()
    }

    @Test
    fun `release cancels pending send and makes session inert`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val input = buildJsonObject { put("a", 1) }
        val result = buildJsonObject { put("ok", true) }
        val session = session(
            sent,
            toolCall = ViewCallData(input, null),
        )
        session.onMessage(ready)
        session.release()
        session.release()
        session.onMessage(rpc(8, "ping"))
        session.onMessage(rpc(9, "tools/call", buildJsonObject { put("name", "echo") }))
        session.updateToolCall(ViewCallData(input, result))
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `release keeps initial send that already happened`() = runTest {
        val sent = mutableListOf<JsonObject>()
        val input = buildJsonObject { put("a", 1) }
        val result = buildJsonObject { put("ok", true) }
        val session = session(sent, toolCall = ViewCallData(input, null))
        session.onMessage(ready)
        advanceUntilIdle()
        assertEquals(1, sent.size)
        session.release()
        session.updateToolCall(ViewCallData(input, result))
        session.onMessage(rpc(10, "ping"))
        advanceUntilIdle()
        assertEquals(1, sent.size)
        assertNull(sent.single()["id"])
        assertNotNull(sent.single()["method"])
    }
}
