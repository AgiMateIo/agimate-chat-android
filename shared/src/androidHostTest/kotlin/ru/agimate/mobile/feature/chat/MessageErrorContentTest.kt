package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.agimate.mobile.data.webchat.MessageError
import kotlin.time.Instant

/**
 * Чистая классификация дескриптора ошибки: матрица квоты и все worker-коды.
 */
class MessageErrorContentTest {

    private fun quota(params: Map<String, String>) =
        MessageError(code = "plan.quota_exceeded", params = params).content()

    private fun worker(code: String, params: Map<String, String> = emptyMap()) =
        MessageError(code = code, params = params).content()

    private fun quotaOrFail(params: Map<String, String>): MessageErrorContent.Quota =
        quota(params) as? MessageErrorContent.Quota
            ?: error("expected Quota content for $params")

    private fun workerOrFail(code: String, params: Map<String, String> = emptyMap()): MessageErrorContent.Worker =
        worker(code, params) as? MessageErrorContent.Worker
            ?: error("expected Worker content for $code")

    // --- Quota: window, scope, resource, headline ---

    @Test
    fun `plan quota maps windows and defaults headline to plan`() {
        for ((raw, expected) in listOf(
            "FIVE_HOURS" to QuotaWindow.FIVE_HOURS,
            "WEEK" to QuotaWindow.WEEK,
            "MONTH" to QuotaWindow.OTHER,
            "five_hours" to QuotaWindow.OTHER,
        )) {
            val content = quotaOrFail(mapOf("window" to raw))

            assertEquals(expected, content.window)
            assertEquals(QuotaScope.PLAN, content.scope)
            assertNull(content.resource)
            assertNull(content.purpose)
            assertNull(content.tool)
            assertNull(content.resetsAt)
            assertEquals(QuotaHeadline.PLAN, content.headline)
        }
    }

    @Test
    fun `missing or blank window becomes other`() {
        assertEquals(QuotaWindow.OTHER, quotaOrFail(emptyMap()).window)
        assertEquals(QuotaWindow.OTHER, quotaOrFail(mapOf("window" to "  ")).window)
    }

    @Test
    fun `explicit plan scope and unknown or missing scope fall back to plan`() {
        for (scope in listOf(null, "", "  ", "cap", "Cap", "TEAM", "PLAN")) {
            val params = buildMap {
                if (scope != null) put("scope", scope)
            }
            val content = quotaOrFail(params)

            assertEquals(QuotaScope.PLAN, content.scope)
            assertEquals(QuotaHeadline.PLAN, content.headline)
        }
    }

    @Test
    fun `cap llm with purpose maps to purpose headline`() {
        val content = quotaOrFail(
            mapOf(
                "scope" to "CAP",
                "resource" to "LLM",
                "purpose" to "IMAGE",
                "window" to "WEEK",
            ),
        )

        assertEquals(QuotaScope.CAP, content.scope)
        assertEquals(QuotaResource.LLM, content.resource)
        assertEquals("IMAGE", content.purpose)
        assertNull(content.tool)
        assertEquals(QuotaWindow.WEEK, content.window)
        assertEquals(QuotaHeadline.CAP_PURPOSE, content.headline)
    }

    @Test
    fun `cap llm without purpose or with blank purpose maps to models headline`() {
        for (purpose in listOf(null, "", "   ")) {
            val params = buildMap {
                put("scope", "CAP")
                put("resource", "LLM")
                if (purpose != null) put("purpose", purpose)
            }
            val content = quotaOrFail(params)

            assertEquals(QuotaScope.CAP, content.scope)
            assertEquals(QuotaResource.LLM, content.resource)
            assertNull(content.purpose)
            assertEquals(QuotaHeadline.CAP_MODELS, content.headline)
        }
    }

    @Test
    fun `cap tool with connector and tool name maps to tool headline`() {
        val content = quotaOrFail(
            mapOf(
                "scope" to "CAP",
                "resource" to "TOOL",
                "connectorCode" to "telegram",
                "toolName" to "send_message",
                "purpose" to "CHAT",
            ),
        )

        assertEquals(QuotaScope.CAP, content.scope)
        assertEquals(QuotaResource.TOOL, content.resource)
        assertEquals("telegram.send_message", content.tool)
        assertEquals("CHAT", content.purpose)
        assertEquals(QuotaHeadline.CAP_TOOL, content.headline)
    }

    @Test
    fun `cap tool missing or blank connector or tool name maps to tools headline`() {
        val cases = listOf(
            emptyMap(),
            mapOf("connectorCode" to "telegram"),
            mapOf("toolName" to "send_message"),
            mapOf("connectorCode" to " ", "toolName" to "send_message"),
            mapOf("connectorCode" to "telegram", "toolName" to ""),
        )
        for (extra in cases) {
            val content = quotaOrFail(mapOf("scope" to "CAP", "resource" to "TOOL") + extra)

            assertEquals(QuotaScope.CAP, content.scope)
            assertEquals(QuotaResource.TOOL, content.resource)
            assertNull(content.tool)
            assertEquals(QuotaHeadline.CAP_TOOLS, content.headline)
        }
    }

    @Test
    fun `cap with unknown or missing resource keeps cap scope but plan headline`() {
        for (resource in listOf(null, "", "  ", "llm", "Unknown")) {
            val params = buildMap {
                put("scope", "CAP")
                if (resource != null) put("resource", resource)
            }
            val content = quotaOrFail(params)

            assertEquals(QuotaScope.CAP, content.scope)
            assertNull(content.resource)
            assertNull(content.purpose)
            assertNull(content.tool)
            assertEquals(QuotaHeadline.PLAN, content.headline)
        }
    }

    @Test
    fun `plan scope ignores resource and purpose`() {
        val content = quotaOrFail(
            mapOf(
                "scope" to "PLAN",
                "resource" to "LLM",
                "purpose" to "CHAT",
            ),
        )

        assertEquals(QuotaScope.PLAN, content.scope)
        assertEquals(QuotaResource.LLM, content.resource)
        assertEquals("CHAT", content.purpose)
        assertEquals(QuotaHeadline.PLAN, content.headline)
    }

    @Test
    fun `resetsAt parses zoned and zoneless timestamps as UTC`() {
        val expected = Instant.parse("2026-12-18T12:00:00Z")

        assertEquals(expected, quotaOrFail(mapOf("resetsAt" to "2026-12-18T12:00:00Z")).resetsAt)
        assertEquals(expected, quotaOrFail(mapOf("resetsAt" to "2026-12-18T12:00:00")).resetsAt)
        assertEquals(
            expected,
            quotaOrFail(mapOf("resetsAt" to "2026-12-18T15:00:00+03:00")).resetsAt,
        )
    }

    @Test
    fun `invalid or blank resetsAt becomes null`() {
        for (raw in listOf("", "   ", "not-a-date", "2026-13-40T99:99:99Z")) {
            assertNull(quotaOrFail(mapOf("resetsAt" to raw)).resetsAt)
        }
        assertNull(quotaOrFail(emptyMap()).resetsAt)
    }

    @Test
    fun `unknown quota params are ignored`() {
        val content = quotaOrFail(
            mapOf(
                "window" to "WEEK",
                "futureField" to "whatever",
                "scope" to "PLAN",
            ),
        )

        assertEquals(QuotaWindow.WEEK, content.window)
        assertEquals(QuotaScope.PLAN, content.scope)
    }

    // --- Worker ---

    @Test
    fun `step limit code maps to STEP_LIMIT`() {
        val content = workerOrFail("agent.step_limit_exceeded", mapOf("limit" to "12"))

        assertEquals(WorkerErrorKind.STEP_LIMIT, content.kind)
        assertNull(content.httpStatus)
    }

    @Test
    fun `model unavailable maps reasons and falls back to generic`() {
        assertEquals(
            WorkerErrorKind.MODEL_NOT_CONFIGURED,
            workerOrFail("llm.model_unavailable", mapOf("reason" to "not_configured")).kind,
        )
        assertEquals(
            WorkerErrorKind.MODEL_UNAVAILABLE,
            workerOrFail("llm.model_unavailable", mapOf("reason" to "unavailable")).kind,
        )
        for (params in listOf(
            emptyMap(),
            mapOf("reason" to ""),
            mapOf("reason" to "something_else"),
            mapOf("reason" to "UNAVAILABLE"),
        )) {
            assertEquals(
                WorkerErrorKind.MODEL_UNAVAILABLE_GENERIC,
                workerOrFail("llm.model_unavailable", params).kind,
            )
        }
    }

    @Test
    fun `auth failed ignores http status`() {
        val content = workerOrFail("llm.auth_failed", mapOf("httpStatus" to "403"))

        assertEquals(WorkerErrorKind.AUTH_FAILED, content.kind)
        assertNull(content.httpStatus)
    }

    @Test
    fun `call failed with http status becomes CALL_FAILED_STATUS`() {
        val content = workerOrFail("llm.call_failed", mapOf("httpStatus" to "503"))

        assertEquals(WorkerErrorKind.CALL_FAILED_STATUS, content.kind)
        assertEquals("503", content.httpStatus)
    }

    @Test
    fun `call failed with missing or blank status becomes CALL_FAILED`() {
        for (params in listOf(emptyMap(), mapOf("httpStatus" to ""), mapOf("httpStatus" to "  "))) {
            val content = workerOrFail("llm.call_failed", params)

            assertEquals(WorkerErrorKind.CALL_FAILED, content.kind)
            assertNull(content.httpStatus)
        }
    }

    @Test
    fun `remaining worker codes map to their kinds`() {
        assertEquals(WorkerErrorKind.EMPTY_RESPONSE, workerOrFail("llm.empty_response").kind)
        assertEquals(WorkerErrorKind.TRUNCATED, workerOrFail("llm.response_truncated").kind)
        assertEquals(WorkerErrorKind.FILTERED, workerOrFail("llm.response_filtered").kind)
        assertEquals(WorkerErrorKind.INTERNAL, workerOrFail("internal.error").kind)
    }

    @Test
    fun `worker codes carry no http status unless call failed with status`() {
        for (code in listOf(
            "agent.step_limit_exceeded",
            "llm.model_unavailable",
            "llm.auth_failed",
            "llm.empty_response",
            "llm.response_truncated",
            "llm.response_filtered",
            "internal.error",
        )) {
            assertNull(workerOrFail(code, mapOf("httpStatus" to "500")).httpStatus)
        }
    }

    @Test
    fun `worker response_truncated ignores reason and unknown params`() {
        val content = workerOrFail(
            "llm.response_truncated",
            mapOf("reason" to "LENGTH", "unknown" to "x"),
        )

        assertEquals(WorkerErrorKind.TRUNCATED, content.kind)
        assertNull(content.httpStatus)
    }

    @Test
    fun `unknown or empty codes return null`() {
        assertNull(worker(""))
        assertNull(worker("   "))
        assertNull(worker("plan.unknown"))
        assertNull(worker("llm.call_failed_v2"))
        assertNull(MessageError(code = "unknown.code", params = mapOf("window" to "WEEK")).content())
    }
}
