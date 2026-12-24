package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Общие правила песочницы: что странице вью можно загрузить по сети и куда ей можно перейти.
 *
 * Правила не зависят от платформы: iOS и desktop (CEF) принимают по ним одинаковые решения, а
 * Android держит свой WebView-адаптер и на этой итерации в общий слой не переведён. Тесты
 * фиксируют границу между локальными схемами, своим origin и точным allow-list из [ViewPolicy].
 */
class ViewSandboxPolicyTest {

    private val policy = ViewCsp.policy(
        ViewExternalDomains(
            resourceDomains = listOf("https://cdn.example.com"),
            connectDomains = listOf("https://api.example.com:8443"),
        ),
    )

    @Test
    fun `local and own scheme requests are allowed while other agimateview hosts are blocked`() {
        assertEquals(ViewResourceDecision.ALLOW_LOCAL, decideViewResourceRequest("data", null, -1, policy))
        assertEquals(ViewResourceDecision.ALLOW_LOCAL, decideViewResourceRequest("blob", null, -1, policy))
        assertEquals(ViewResourceDecision.ALLOW_LOCAL, decideViewResourceRequest("about", null, -1, policy))
        assertEquals(
            ViewResourceDecision.ALLOW_LOCAL,
            decideViewResourceRequest("agimateview", "views", -1, policy),
        )
        assertEquals(
            ViewResourceDecision.BLOCK,
            decideViewResourceRequest("agimateview", "views.evil", -1, policy),
        )
        assertEquals(ViewResourceDecision.BLOCK, decideViewResourceRequest("file", null, -1, policy))
        assertEquals(
            ViewResourceDecision.ALLOW_LOCAL,
            decideViewResourceRequest("agimateview", "preview", -1, policy, ownHost = "preview"),
        )
    }

    @Test
    fun `only exact allowlisted https origins reach the network`() {
        assertEquals(
            ViewResourceDecision.ALLOW_NETWORK,
            decideViewResourceRequest("https", "cdn.example.com", 443, policy),
        )
        assertEquals(
            ViewResourceDecision.ALLOW_NETWORK,
            decideViewResourceRequest("https", "api.example.com", 8443, policy),
        )
        assertEquals(
            ViewResourceDecision.BLOCK,
            decideViewResourceRequest("https", "cdn.example.com", 8443, policy),
        )
        assertEquals(
            ViewResourceDecision.BLOCK,
            decideViewResourceRequest("https", "example.com", 443, policy),
        )
        assertEquals(
            ViewResourceDecision.BLOCK,
            decideViewResourceRequest("http", "cdn.example.com", 80, policy),
        )
        assertEquals(ViewResourceDecision.BLOCK, decideViewResourceRequest(null, null, -1, policy))
    }

    @Test
    fun `navigation allows only own origin and main-frame https links`() {
        val rule = ViewNavigationRule()
        assertEquals(
            ViewNavigationDecision.Allow,
            rule.decide("agimateview", "views", "agimateview://views/page.html", isMainFrame = false),
        )
        assertEquals(
            ViewNavigationDecision.Cancel,
            rule.decide("agimateview", "views.evil", "agimateview://views.evil/", isMainFrame = true),
        )
        assertEquals(
            ViewNavigationDecision.OpenExternal("https://a.test/"),
            rule.decide("https", "a.test", "https://a.test/", isMainFrame = true),
        )
        assertEquals(
            ViewNavigationDecision.Cancel,
            rule.decide("https", "a.test", "https://a.test/", isMainFrame = false),
        )
        assertEquals(
            ViewNavigationDecision.Cancel,
            rule.decide("http", "a.test", "http://a.test/", isMainFrame = true),
        )
        assertEquals(
            ViewNavigationDecision.Cancel,
            rule.decide("javascript", null, "javascript:alert(1)", isMainFrame = true),
        )
    }

    @Test
    fun `strict preview rule cancels every navigation including external https`() {
        val rule = ViewNavigationRule(ownHost = "preview", allowExternalLinks = false)
        assertEquals(
            ViewNavigationDecision.Allow,
            rule.decide("agimateview", "preview", "agimateview://preview/document.html", isMainFrame = true),
        )
        assertIs<ViewNavigationDecision.Cancel>(
            rule.decide("https", "a.test", "https://a.test/", isMainFrame = true),
        )
    }
}
