package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class IosViewSchemeResponderTest {

    @Test
    fun `wrapper and page are served once with their csp then forbidden`() {
        var wrapper: String? = "<html>host</html>"
        var view: String? = "<html>page</html>"
        val policy = ViewCsp.policy(ViewExternalDomains(resourceDomains = listOf("https://cdn.example.com")))
        val responder = IosViewSchemeResponder({ wrapper }, { view }, { policy })

        val first = responder.respond("agimateview://views/host.html", "GET")
        assertIs<IosSchemeResponse.Html>(first)
        assertEquals("<html>host</html>", first.html)
        assertEquals(IosViewWrapper.WRAPPER_CSP, first.csp)
        assertIs<IosSchemeResponse.Forbidden>(responder.respond("agimateview://views/host.html", "GET"))

        val page = responder.respond("agimateview://views/page.html", "GET")
        assertIs<IosSchemeResponse.Html>(page)
        assertEquals("<html>page</html>", page.html)
        assertEquals(policy.header, page.csp)
        assertIs<IosSchemeResponse.Forbidden>(responder.respond("agimateview://views/page.html", "GET"))

        assertIs<IosSchemeResponse.Forbidden>(responder.respond("agimateview://views/other.html", "GET"))
        assertIs<IosSchemeResponse.Forbidden>(responder.respond("agimateview://views/host.html", "POST"))
        assertIs<IosSchemeResponse.Forbidden>(responder.respond("https://example.com/", "GET"))
    }

    @Test
    fun `get method is matched case-insensitively`() {
        val responder = IosViewSchemeResponder(
            { "<html>host</html>" },
            { null },
            { ViewCsp.policy(null) },
        )
        val served = responder.respond(IosViewWrapper.URL, "get")
        assertIs<IosSchemeResponse.Html>(served)
        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.URL, "GET"))
    }

    @Test
    fun `released responder forbids documents and drops its sources`() {
        var wrapper: String? = "<html>host</html>"
        var view: String? = "<html>page</html>"
        val responder = IosViewSchemeResponder({ wrapper }, { view }, { ViewCsp.policy(null) })
        responder.release()

        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.URL, "GET"))
        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.VIEW_URL, "GET"))
        wrapper = "<html>host2</html>"
        view = "<html>page2</html>"
        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.URL, "GET"))
        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.VIEW_URL, "GET"))
        responder.release()
    }

    @Test
    fun `missing document is forbidden and does not consume later success`() {
        var wrapper: String? = null
        var view: String? = null
        val responder = IosViewSchemeResponder({ wrapper }, { view }, { ViewCsp.policy(null) })

        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.URL, "GET"))
        wrapper = "<html>host</html>"
        val host = responder.respond(IosViewWrapper.URL, "GET")
        assertIs<IosSchemeResponse.Html>(host)
        assertEquals("<html>host</html>", host.html)
        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.URL, "GET"))

        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.VIEW_URL, "GET"))
        view = "<html>page</html>"
        val page = responder.respond(IosViewWrapper.VIEW_URL, "GET")
        assertIs<IosSchemeResponse.Html>(page)
        assertEquals("<html>page</html>", page.html)
        assertIs<IosSchemeResponse.Forbidden>(responder.respond(IosViewWrapper.VIEW_URL, "GET"))
    }
}
