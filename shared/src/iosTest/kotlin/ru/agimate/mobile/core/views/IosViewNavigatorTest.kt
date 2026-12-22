package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class IosViewNavigatorTest {

    @Test
    fun `host origin is allowed in main frame and subframe`() {
        assertEquals(
            IosNavigationDecision.Allow,
            decideIosNavigation("agimateview", "views", IosViewWrapper.URL, isMainFrame = true),
        )
        assertEquals(
            IosNavigationDecision.Allow,
            decideIosNavigation("agimateview", "views", IosViewWrapper.VIEW_URL, isMainFrame = false),
        )
    }

    @Test
    fun `https main frame opens externally while subframe and other schemes cancel`() {
        val external = decideIosNavigation(
            scheme = "https",
            host = "example.com",
            url = "https://example.com/page",
            isMainFrame = true,
        )
        assertIs<IosNavigationDecision.OpenExternal>(external)
        assertEquals("https://example.com/page", external.url)

        assertEquals(
            IosNavigationDecision.Cancel,
            decideIosNavigation("https", "example.com", "https://example.com/page", isMainFrame = false),
        )
        assertEquals(
            IosNavigationDecision.Cancel,
            decideIosNavigation("http", "example.com", "http://example.com/page", isMainFrame = true),
        )
        assertEquals(
            IosNavigationDecision.Cancel,
            decideIosNavigation("javascript", null, "javascript:alert(1)", isMainFrame = true),
        )
        assertEquals(
            IosNavigationDecision.Cancel,
            decideIosNavigation("agimateview", "views.evil", "agimateview://views.evil/x", isMainFrame = true),
        )
    }
}
