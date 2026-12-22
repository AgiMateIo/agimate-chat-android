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

    @Test
    fun `loopback redirect carries the login code`() {
        assertEquals(
            AuthRedirect.Code("one-time-code"),
            AuthRedirect.parse(
                "http://127.0.0.1:41234/callback?state=abc&code=one-time-code",
                allowLoopback = true,
            ),
        )
    }

    @Test
    fun `loopback link proof and error are parsed`() {
        assertEquals(
            AuthRedirect.LinkProof("p", AuthProvider.GITHUB),
            AuthRedirect.parse(
                "http://127.0.0.1:41234/callback?state=abc&link_proof=p&provider=github",
                allowLoopback = true,
            ),
        )
        assertEquals(
            AuthRedirect.Failed("access_denied"),
            AuthRedirect.parse(
                "http://127.0.0.1:41234/callback?state=abc&error=access_denied",
                allowLoopback = true,
            ),
        )
    }

    @Test
    fun `loopback redirect is ignored unless explicitly allowed`() {
        val url = "http://127.0.0.1:41234/callback?state=abc&code=x"

        assertNull(AuthRedirect.parse(url))
        assertNull(AuthRedirect.parse(url, allowLoopback = false))
    }

    @Test
    fun `foreign loopback shapes are ignored`() {
        val urls = listOf(
            "http://127.0.0.1/callback?state=abc&code=x",
            "http://127.0.0.1:0/callback?state=abc&code=x",
            "https://127.0.0.1:41234/callback?state=abc&code=x",
            "http://localhost:41234/callback?state=abc&code=x",
            "http://127.0.0.2:41234/callback?state=abc&code=x",
            "http://127.0.0.1:41234/callback/x?state=abc&code=x",
            "http://127.0.0.1:41234/other?state=abc&code=x",
            "http://user@127.0.0.1:41234/callback?state=abc&code=x",
            "http://127.0.0.1:41234/callback?state=abc&code=x#f",
            "http://127.0.0.1:41234/callback?code=x",
            "http://127.0.0.1:41234/callback?state=%20&code=x",
        )

        urls.forEach { url ->
            assertNull(AuthRedirect.parse(url, allowLoopback = true), url)
        }
    }

    @Test
    fun `loopback redirect with duplicate or unknown query params is ignored`() {
        val urls = listOf(
            "http://127.0.0.1:41234/callback?state=abc&state=abc&code=x",
            "http://127.0.0.1:41234/callback?state=abc&code=x&code=y",
            "http://127.0.0.1:41234/callback?state=abc&code=x&next=//evil",
            "http://127.0.0.1:41234/callback?state=abc&link_proof=p&code=x",
        )

        urls.forEach { url ->
            assertNull(AuthRedirect.parse(url, allowLoopback = true), url)
        }
    }
}
