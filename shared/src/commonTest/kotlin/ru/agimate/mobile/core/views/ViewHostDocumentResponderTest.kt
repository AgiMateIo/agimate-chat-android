package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ViewHostDocumentResponderTest {

    @Test
    fun `wrapper and page are served once with their csp then forbidden`() {
        val policy = ViewCsp.policy(ViewExternalDomains(resourceDomains = listOf("https://cdn.example.com")))
        val responder = ViewHostDocumentResponder(
            wrapper = { "<html>host</html>" },
            view = { "<html>page</html>" },
            policy = { policy },
        )

        val host = responder.respond(ViewHostAddress.URL, "GET")
        assertIs<ViewHostDocumentResponse.Html>(host)
        assertEquals("<html>host</html>", host.html)
        assertEquals(viewWrapperCsp(ViewHostAddress.ORIGIN), host.csp)
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.URL, "GET"))

        val page = responder.respond(ViewHostAddress.VIEW_URL, "GET")
        assertIs<ViewHostDocumentResponse.Html>(page)
        assertEquals("<html>page</html>", page.html)
        assertEquals(policy.header, page.csp)
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.VIEW_URL, "GET"))

        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond("agimateview://views/other.html", "GET"))
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.URL, "POST"))
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond("https://example.com/", "GET"))
    }

    @Test
    fun `get method is matched case-insensitively`() {
        val responder = ViewHostDocumentResponder(
            wrapper = { "<html>host</html>" },
            view = { null },
            policy = { ViewCsp.policy(null) },
        )

        assertIs<ViewHostDocumentResponse.Html>(responder.respond(ViewHostAddress.URL, "get"))
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.URL, "GET"))
    }

    @Test
    fun `missing document does not consume the one shot and release forbids everything`() {
        var wrapper: String? = null
        var view: String? = null
        val responder = ViewHostDocumentResponder(
            wrapper = { wrapper },
            view = { view },
            policy = { ViewCsp.policy(null) },
        )

        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.URL, "GET"))
        wrapper = "<html>host</html>"
        assertIs<ViewHostDocumentResponse.Html>(responder.respond(ViewHostAddress.URL, "GET"))
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.URL, "GET"))

        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.VIEW_URL, "GET"))
        view = "<html>page</html>"
        assertIs<ViewHostDocumentResponse.Html>(responder.respond(ViewHostAddress.VIEW_URL, "GET"))

        responder.release()
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.URL, "GET"))
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.VIEW_URL, "GET"))
    }

    @Test
    fun `released responder drops its sources`() {
        var wrapper: String? = "<html>host</html>"
        var view: String? = "<html>page</html>"
        val responder = ViewHostDocumentResponder(
            wrapper = { wrapper },
            view = { view },
            policy = { ViewCsp.policy(null) },
        )
        responder.release()

        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.URL, "GET"))
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.VIEW_URL, "GET"))
        wrapper = "<html>host2</html>"
        view = "<html>page2</html>"
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.URL, "GET"))
        assertIs<ViewHostDocumentResponse.Forbidden>(responder.respond(ViewHostAddress.VIEW_URL, "GET"))
        responder.release()
    }

    @Test
    fun `wrapper csp frames only the given origin`() {
        assertEquals(
            "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
                "frame-src agimateview://views",
            viewWrapperCsp("agimateview://views"),
        )
    }
}
