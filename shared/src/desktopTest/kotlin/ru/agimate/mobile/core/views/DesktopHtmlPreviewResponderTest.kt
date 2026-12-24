package ru.agimate.mobile.core.views

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DesktopHtmlPreviewResponderTest {

    private inline fun withTemp(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("agimate-html-preview-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `preview address is the dedicated preview document`() {
        assertEquals("preview", DesktopHtmlPreviewAddress.HOST)
        assertEquals("agimateview://preview/document.html", DesktopHtmlPreviewAddress.URL)
    }

    @Test
    fun `preview document is served once with strict csp and file bytes`() = withTemp { dir ->
        val html = dir.resolve("page.html").toFile().apply { writeText("<h1>hi</h1>") }
        val responder = DesktopHtmlPreviewResponder(file = { html })
        val served = responder.respond(DesktopHtmlPreviewAddress.URL, "GET")
        assertIs<DesktopDocument.FileBytes>(served)
        assertEquals(html, served.file)
        assertEquals(ViewCsp.policy(null).header, served.csp)
        assertEquals("text/html", served.contentType)
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
        assertIs<DesktopDocument.Forbidden>(responder.respond("agimateview://views/host.html", "GET"))
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "POST"))
    }

    @Test
    fun `missing file does not consume the one shot and release forbids`() = withTemp { dir ->
        val html = dir.resolve("page.html").toFile().apply { writeText("x") }
        var file: File? = null
        val responder = DesktopHtmlPreviewResponder(file = { file })
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
        file = html
        assertIs<DesktopDocument.FileBytes>(responder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
        responder.release()
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
    }

    @Test
    fun `release before serving forbids and drops the source`() = withTemp { dir ->
        val html = dir.resolve("page.html").toFile().apply { writeText("x") }
        var calls = 0
        val responder = DesktopHtmlPreviewResponder(file = { calls++; html })
        responder.release()
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
        responder.release()
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
        assertEquals(0, calls)
    }

    @Test
    fun `only get is served and method is matched case-insensitively`() = withTemp { dir ->
        val html = dir.resolve("page.html").toFile().apply { writeText("x") }
        val responder = DesktopHtmlPreviewResponder(file = { html })
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "POST"))
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "HEAD"))
        assertIs<DesktopDocument.Forbidden>(responder.respond("agimateview://preview/other.html", "GET"))
        assertIs<DesktopDocument.FileBytes>(responder.respond(DesktopHtmlPreviewAddress.URL, "get"))
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
    }

    @Test
    fun `invalid files are forbidden without consuming the one shot`() = withTemp { dir ->
        val html = dir.resolve("page.html").toFile().apply { writeText("<p>ok</p>") }
        val text = dir.resolve("notes.txt").toFile().apply { writeText("no") }
        val noExtension = dir.resolve("page").toFile().apply { writeText("no") }
        val folder = dir.resolve("folder.html").toFile().apply { mkdirs() }
        val missing = dir.resolve("missing.html").toFile()
        var file: File? = text
        val responder = DesktopHtmlPreviewResponder(file = { file })

        listOf(text, noExtension, folder, missing).forEach { candidate ->
            file = candidate
            assertIs<DesktopDocument.Forbidden>(
                responder.respond(DesktopHtmlPreviewAddress.URL, "GET"),
                "candidate: $candidate",
            )
        }
        file = html
        val served = responder.respond(DesktopHtmlPreviewAddress.URL, "GET")
        assertIs<DesktopDocument.FileBytes>(served)
        assertEquals(html, served.file)
    }

    @Test
    fun `symlink and broken symlink are forbidden`() = withTemp { dir ->
        val html = dir.resolve("page.html").toFile().apply { writeText("x") }
        val link = dir.resolve("link.html").toFile()
        val broken = dir.resolve("broken.html").toFile()
        val created = runCatching { Files.createSymbolicLink(link.toPath(), html.toPath()) }.isSuccess &&
            runCatching { Files.createSymbolicLink(broken.toPath(), dir.resolve("gone.html")) }.isSuccess
        if (!created) return@withTemp

        val responder = DesktopHtmlPreviewResponder(file = { link })
        assertIs<DesktopDocument.Forbidden>(responder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
        val brokenResponder = DesktopHtmlPreviewResponder(file = { broken })
        assertIs<DesktopDocument.Forbidden>(brokenResponder.respond(DesktopHtmlPreviewAddress.URL, "GET"))

        val realResponder = DesktopHtmlPreviewResponder(file = { html })
        assertIs<DesktopDocument.FileBytes>(realResponder.respond(DesktopHtmlPreviewAddress.URL, "GET"))
    }

    @Test
    fun `content type follows the html or xhtml extension without charset`() = withTemp { dir ->
        listOf(
            "page.xhtml" to "application/xhtml+xml",
            "page.XHTML" to "application/xhtml+xml",
            "page.htm" to "text/html",
            "PAGE.HTML" to "text/html",
        ).forEach { (name, expected) ->
            val file = dir.resolve(name).toFile().apply { writeText("x") }
            val responder = DesktopHtmlPreviewResponder(file = { file })
            val served = responder.respond(DesktopHtmlPreviewAddress.URL, "GET")
            assertIs<DesktopDocument.FileBytes>(served, name)
            assertEquals(expected, served.contentType, name)
        }
    }
}
