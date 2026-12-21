package ru.agimate.mobile.core.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopBrowserLauncherTest {

    @Test
    fun `plain web url has no custom scheme redirect`() {
        assertFalse(hasCustomSchemeRedirect("https://example.com/oauth?client_id=1&state=abc"))
    }

    @Test
    fun `redirect parameter starting with agimate scheme is rejected`() {
        assertTrue(hasCustomSchemeRedirect("https://example.com/oauth?redirect_uri=agimate://auth/callback"))
        assertTrue(hasCustomSchemeRedirect("https://example.com/oauth?redirect_uri=AGIMATE://auth/callback"))
        assertTrue(hasCustomSchemeRedirect("https://example.com/oauth?next=agimate://"))
    }

    @Test
    fun `percent encoded agimate scheme in query is rejected`() {
        assertTrue(
            hasCustomSchemeRedirect(
                "https://example.com/oauth?redirect_uri=agimate%3A%2F%2Fauth%2Fcallback",
            ),
        )
        assertTrue(
            hasCustomSchemeRedirect(
                "https://example.com/oauth?state=1&redirect=https://example.com/x?to=agimate%3a%2f%2f",
            ),
        )
    }

    @Test
    fun `double encoded and nested query redirects are rejected`() {
        assertTrue(
            hasCustomSchemeRedirect(
                "https://example.com/oauth?redirect_uri=agimate%253A%252F%252Fauth%252Fcallback",
            ),
        )
        assertTrue(
            hasCustomSchemeRedirect(
                "https://example.com/oauth?next=https%3A%2F%2Fexample.com%2Fx%3Fto%3Dagimate%253A%252F%252Fauth",
            ),
        )
        assertTrue(
            hasCustomSchemeRedirect(
                "https://example.com/oauth?next=https%3A%2F%2Fexample.com%2Fcallback%3Fnext%3Dagimate%253A%252F%252Fauth",
            ),
        )
    }

    @Test
    fun `scheme anywhere in query value is rejected`() {
        assertTrue(hasCustomSchemeRedirect("https://example.com/oauth?next=prefix-agimate://auth/callback"))
        assertTrue(hasCustomSchemeRedirect("https://example.com/oauth?next=prefix-agimate%3A%2F%2Fauth"))
    }

    @Test
    fun `undecodable query is rejected`() {
        assertTrue(hasCustomSchemeRedirect("https://example.com/oauth?next=%zz"))
    }

    @Test
    fun `scheme only in path or host is not treated as query redirect`() {
        assertFalse(hasCustomSchemeRedirect("https://example.com/agimate://not-a-param"))
    }
}
