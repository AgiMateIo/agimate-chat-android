package ru.agimate.mobile.core.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlinx.io.IOException
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.shared.generated.resources.*

class ApiExceptionTest {

    @Test
    fun `server message wins over default text`() {
        val error = assertIs<ApiException.NotFound>(ApiException.of(404, "нет"))
        assertEquals(UiText.Raw("нет"), error.text)
    }

    @Test
    fun `503 without message falls back to server error text`() {
        val error = assertIs<ApiException.Server>(ApiException.of(503, null))
        assertEquals(503, error.code)
        assertEquals(uiText(Res.string.error_server), error.text)
    }

    @Test
    fun `blank server message falls back to code text`() {
        val error = assertIs<ApiException.Server>(ApiException.of(418, "  "))
        assertEquals(418, error.code)
        assertEquals(uiText(Res.string.error_code, 418), error.text)
    }

    @Test
    fun `404 without message falls back to not found text`() {
        val error = assertIs<ApiException.NotFound>(ApiException.of(404, null))
        assertEquals(uiText(Res.string.error_not_found), error.text)
    }

    @Test
    fun `io exception maps to offline`() {
        val cause = IOException("boom")
        val error = assertIs<ApiException.Offline>(cause.toApiException())
        assertSame(cause, error.cause)
    }

    @Test
    fun `unexpected exception maps to malformed`() {
        val error = assertIs<ApiException.Malformed>(IllegalStateException("boom").toApiException())
        assertEquals(uiText(Res.string.error_unexpected), error.text)
        assertEquals("boom", error.message)
    }

    @Test
    fun `api exception passes through unchanged`() {
        val original = ApiException.NotFound(uiText("нет"))
        assertSame(original, original.toApiException())
    }
}
