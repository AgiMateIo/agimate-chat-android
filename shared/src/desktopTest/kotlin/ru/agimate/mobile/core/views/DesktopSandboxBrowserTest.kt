package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Чистая часть песочницы desktop-браузера: разбор URL перед общими решениями [ViewNavigationRule]
 * и [decideViewResourceRequest]. Сам CEF-браузер в юнит-тестах не поднимается.
 */
class DesktopSandboxBrowserTest {

    @Test
    fun `url parts separate scheme host and port for routing decisions`() {
        assertEquals(DesktopUrlParts("agimateview", "views", -1), parseDesktopUrl("agimateview://views/page.html"))
        assertEquals(DesktopUrlParts("agimateview", "views.evil", -1), parseDesktopUrl("agimateview://views.evil/x"))
        assertEquals(
            DesktopUrlParts("https", "api.example.com", 8443),
            parseDesktopUrl("https://api.example.com:8443/v1?q=1"),
        )
        assertEquals(DesktopUrlParts("https", "cdn.example.com", -1), parseDesktopUrl("https://cdn.example.com/x.js"))
        assertEquals(DesktopUrlParts("file", null, -1), parseDesktopUrl("file:///etc/passwd"))
    }

    @Test
    fun `local schemes parse without uri syntax constraints`() {
        assertEquals(DesktopUrlParts("data", null, -1), parseDesktopUrl("data:text/html,hello world"))
        assertEquals(DesktopUrlParts("blob", null, -1), parseDesktopUrl("blob:agimateview://views/id"))
        assertEquals(DesktopUrlParts("about", null, -1), parseDesktopUrl("about:blank"))
    }

    @Test
    fun `malformed urls fail closed`() {
        val policy = ViewCsp.policy(null)
        listOf("", "not a url", ":no-scheme", "1http://x", "https://exa mple.com/").forEach { url ->
            val parts = parseDesktopUrl(url)
            assertNull(parts.scheme, "scheme for $url")
            assertEquals(
                ViewResourceDecision.BLOCK,
                decideViewResourceRequest(parts.scheme, parts.host, parts.port, policy),
                "decision for $url",
            )
        }
    }

    @Test
    fun `parsed requests go through shared sandbox policy`() {
        val policy = ViewCsp.policy(ViewExternalDomains(resourceDomains = listOf("https://cdn.example.com")))
        fun decide(url: String): ViewResourceDecision {
            val parts = parseDesktopUrl(url)
            return decideViewResourceRequest(parts.scheme, parts.host, parts.port, policy)
        }

        assertEquals(ViewResourceDecision.ALLOW_LOCAL, decide("agimateview://views/host.html"))
        assertEquals(ViewResourceDecision.ALLOW_LOCAL, decide("data:image/png;base64,AAAA"))
        assertEquals(ViewResourceDecision.ALLOW_LOCAL, decide("blob:agimateview://views/1"))
        assertEquals(ViewResourceDecision.ALLOW_NETWORK, decide("https://cdn.example.com/a.js"))
        assertEquals(ViewResourceDecision.BLOCK, decide("agimateview://views.evil/page.html"))
        assertEquals(ViewResourceDecision.BLOCK, decide("https://example.org/"))
        assertEquals(ViewResourceDecision.BLOCK, decide("http://cdn.example.com/"))
        assertEquals(ViewResourceDecision.BLOCK, decide("file:///etc/passwd"))
    }
}
