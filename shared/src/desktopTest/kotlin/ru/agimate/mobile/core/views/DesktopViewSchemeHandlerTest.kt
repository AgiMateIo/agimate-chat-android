package ru.agimate.mobile.core.views

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopViewSchemeHandlerTest {

    @Test
    fun `scheme response carries csp no-store and explicit content type`() {
        assertEquals(
            mapOf(
                "Content-Type" to "text/html; charset=utf-8",
                "Content-Security-Policy" to "default-src 'none'",
                "Cache-Control" to "no-store",
            ),
            desktopSchemeHeaders("default-src 'none'"),
        )
        assertEquals(
            mapOf(
                "Content-Type" to "application/xhtml+xml",
                "Content-Security-Policy" to "default-src 'none'",
                "Cache-Control" to "no-store",
            ),
            desktopSchemeHeaders("default-src 'none'", "application/xhtml+xml"),
        )
    }

    @Test
    fun `html document resolves once and streams utf8 bytes with csp`() {
        var calls = 0
        val response = DesktopSchemeResponse("agimateview://views/page.html", "GET") { _, _ ->
            calls++
            DesktopDocument.Html("<p>привет</p>", "default-src 'none'")
        }

        val first = response.prepare()
        val second = response.prepare()
        assertEquals(first, second)
        assertEquals(1, calls)
        assertEquals(200, first.status)
        assertEquals("text/html", first.mimeType)
        assertEquals("<p>привет</p>".encodeToByteArray().size.toLong(), first.length)
        assertEquals(
            mapOf(
                "Content-Type" to "text/html; charset=utf-8",
                "Content-Security-Policy" to "default-src 'none'",
                "Cache-Control" to "no-store",
            ),
            first.headers,
        )
        assertEquals(0L, response.skip(0))

        val buffer = ByteArray(4)
        val bytes = mutableListOf<Byte>()
        while (true) {
            val read = response.read(buffer, buffer.size)
            if (read <= 0) {
                assertEquals(0, read)
                break
            }
            repeat(read) { bytes += buffer[it] }
        }
        assertEquals("<p>привет</p>", bytes.toByteArray().decodeToString())
        assertEquals(0, response.read(buffer, buffer.size))
    }

    @Test
    fun `forbidden and failing documents are 403 without body`() {
        val forbidden = DesktopSchemeResponse("agimateview://views/page.html", "GET") { _, _ ->
            DesktopDocument.Forbidden
        }
        val prepared = forbidden.prepare()
        assertEquals(403, prepared.status)
        assertEquals(0L, prepared.length)
        assertEquals("text/plain", prepared.mimeType)
        assertEquals("text/plain; charset=utf-8", prepared.headers["Content-Type"])
        assertEquals("no-store", prepared.headers["Cache-Control"])
        assertNull(prepared.headers["Content-Security-Policy"])
        assertEquals(0, forbidden.read(ByteArray(8), 8))

        val failing = DesktopSchemeResponse("agimateview://views/page.html", "GET") { _, _ ->
            error("serve failed")
        }
        assertEquals(403, failing.prepare().status)
    }

    @Test
    fun `file bytes stream with document content type and skip cancel contract`() {
        val file = Files.createTempFile("agimate-view-", ".xhtml").toFile()
        try {
            file.writeText("abcdefghij")
            var calls = 0
            val response = DesktopSchemeResponse("agimateview://preview/document.html", "GET") { _, _ ->
                calls++
                DesktopDocument.FileBytes(file, "default-src 'none'", "application/xhtml+xml")
            }

            val prepared = response.prepare()
            assertEquals(1, calls)
            assertEquals(200, prepared.status)
            assertEquals("application/xhtml+xml", prepared.mimeType)
            assertEquals(10L, prepared.length)
            assertEquals("application/xhtml+xml", prepared.headers["Content-Type"])
            assertEquals("default-src 'none'", prepared.headers["Content-Security-Policy"])
            assertEquals("no-store", prepared.headers["Cache-Control"])

            assertEquals(3L, response.skip(3))
            val buffer = ByteArray(2)
            assertEquals(2, response.read(buffer, 2))
            assertEquals("de", buffer.decodeToString())
            // Пропуск за конец файла возвращает фактически пропущенное, а не асинхронный ноль.
            assertEquals(5L, response.skip(100))
            assertEquals(0, response.read(buffer, 2))
            assertEquals(DesktopSchemeResponse.ERR_FAILED.toLong(), response.skip(1))
            response.cancel()
            assertEquals(DesktopSchemeResponse.ERR_FAILED, response.read(buffer, 2))
            assertEquals(DesktopSchemeResponse.ERR_FAILED.toLong(), response.skip(1))
            response.cancel()
        } finally {
            file.delete()
        }
    }

    @Test
    fun `missing file becomes forbidden and cancellation blocks reads`() {
        val missing = File(System.getProperty("java.io.tmpdir"), "agimate-missing-${System.nanoTime()}.html")
        val response = DesktopSchemeResponse("agimateview://preview/document.html", "GET") { _, _ ->
            DesktopDocument.FileBytes(missing, "default-src 'none'", "text/html")
        }
        val prepared = response.prepare()
        assertEquals(403, prepared.status)
        assertEquals(0, response.read(ByteArray(4), 4))

        val html = DesktopSchemeResponse("agimateview://views/page.html", "GET") { _, _ ->
            DesktopDocument.Html("<p>x</p>", "default-src 'none'")
        }
        html.prepare()
        html.cancel()
        assertEquals(DesktopSchemeResponse.ERR_FAILED, html.read(ByteArray(4), 4))
        assertEquals(DesktopSchemeResponse.ERR_FAILED.toLong(), html.skip(1))
    }
}
