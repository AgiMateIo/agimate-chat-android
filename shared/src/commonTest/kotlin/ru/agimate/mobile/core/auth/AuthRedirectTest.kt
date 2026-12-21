package ru.agimate.mobile.core.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Адрес возврата — единственное место, где приложение узнаёт, что круг к провайдеру закончился.
 * Вход и привязка приезжают в один адрес и различаются параметром; чужой адрес и обычный запуск
 * по ярлыку не должны выглядеть как возврат.
 */
class AuthRedirectTest {

    @Test
    fun `scheme redirect carries the login code`() {
        assertEquals(
            AuthRedirect.Code("one-time-code"),
            AuthRedirect.parse("agimate://auth?code=one-time-code"),
        )
    }

    @Test
    fun `app link redirect carries the login code`() {
        assertEquals(
            AuthRedirect.Code("one-time-code"),
            AuthRedirect.parse("https://www.agimate.io/app/auth?code=one-time-code"),
        )
    }

    @Test
    fun `link proof names the provider`() {
        assertEquals(
            AuthRedirect.LinkProof("proof-1", AuthProvider.GITHUB),
            AuthRedirect.parse("agimate://auth?link_proof=proof-1&provider=github"),
        )
    }

    @Test
    fun `error is reported as a failure`() {
        assertEquals(
            AuthRedirect.Failed("access_denied"),
            AuthRedirect.parse("agimate://auth?error=access_denied"),
        )
    }

    @Test
    fun `foreign redirects and non-urls are ignored`() {
        assertNull(AuthRedirect.parse(null))
        assertNull(AuthRedirect.parse(""))
        assertNull(AuthRedirect.parse("not a url"))
        assertNull(AuthRedirect.parse("agimate://other?code=abc"))
        assertNull(AuthRedirect.parse("https://evil.example/app/auth?code=abc"))
        assertNull(AuthRedirect.parse("https://www.agimate.io/app/auth/extra?code=abc"))
    }

    @Test
    fun `code wins over error`() {
        assertEquals(
            AuthRedirect.Code("abc"),
            AuthRedirect.parse("agimate://auth?error=denied&code=abc"),
        )
    }

    @Test
    fun `a blank code without other parameters is an invalid request`() {
        assertEquals(
            AuthRedirect.Failed("invalid_request"),
            AuthRedirect.parse("agimate://auth?code="),
        )
        assertEquals(
            AuthRedirect.Failed("invalid_request"),
            AuthRedirect.parse("agimate://auth"),
        )
    }

    @Test
    fun `query parameters are decoded`() {
        assertEquals(
            AuthRedirect.Code("a/b c"),
            AuthRedirect.parse("agimate://auth?code=a%2Fb%20c"),
        )
    }
}
