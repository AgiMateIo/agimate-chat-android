package ru.agimate.mobile.core.files

import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.ui.text.uiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HtmlPreviewTest {

    @Test
    fun `html mime or generic mime with html extension is detected`() {
        assertTrue(isHtmlFile("report.html", "text/html"))
        assertTrue(isHtmlFile("report.HTM", "TEXT/HTML; charset=utf-8"))
        assertTrue(isHtmlFile("page.xhtml", "application/xhtml+xml"))
        assertTrue(isHtmlFile("page.html", null))
        assertTrue(isHtmlFile("page.htm", "application/octet-stream"))
        assertFalse(isHtmlFile("page.html", "image/png"))
        assertFalse(isHtmlFile("photo.png", "image/png"))
        assertFalse(isHtmlFile(null, "text/plain"))
        assertFalse(isHtmlFile("noext", null))
    }

    @Test
    fun `explicit html mime wins over a missing or non html name`() {
        assertTrue(isHtmlFile(null, "text/html"))
        assertTrue(isHtmlFile("report", "text/html"))
        assertTrue(isHtmlFile("   ", "text/html"))
        assertTrue(isHtmlFile("index.php", "text/html"))
        assertTrue(isHtmlFile(null, "application/xhtml+xml"))
        assertTrue(isHtmlFile("report", "application/xhtml+xml"))
    }

    @Test
    fun `blank mime falls back to extension and html extension is case-insensitive`() {
        assertTrue(isHtmlFile("report.HTML", "  "))
        assertTrue(isHtmlFile("report.html", ""))
        assertTrue(isHtmlFile("page.Htm", " text/html ; charset=utf-8 "))
        assertFalse(isHtmlFile("page.xhtml", null))
        assertFalse(isHtmlFile(null, null))
        assertFalse(isHtmlFile(null, "  "))
        assertFalse(isHtmlFile("", "application/octet-stream"))
    }

    @Test
    fun `preview state exposes the file name in every state`() {
        val file = object : CachedFile {}
        assertEquals("report.html", HtmlPreviewState.Loading("report.html").fileName)
        assertEquals("report.html", HtmlPreviewState.Ready("report.html", file, "text/html").fileName)
        assertEquals("report.html", HtmlPreviewState.Failed("report.html", uiText("broken")).fileName)
    }
}
