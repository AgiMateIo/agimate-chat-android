package ru.agimate.mobile.data.drafts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.agimate.mobile.data.files.PendingAttachment

class DraftMutationsTest {

    private fun uploaded(localId: String, fileId: String = "agf_$localId") = PendingAttachment(
        localId = localId,
        name = "$localId.png",
        mime = "image/png",
        sizeBytes = 100,
        uri = null,
        fileId = fileId,
        uploading = true,
    )

    private fun pending(localId: String) = PendingAttachment(
        localId = localId,
        name = "$localId.mp4",
        mime = "video/mp4",
        sizeBytes = 200,
        uri = null,
        fileId = null,
        uploading = true,
    )

    @Test
    fun `restore writes text and attachments under the key`() {
        val result = emptyMap<String, Draft>().withRestored(
            key = "s-1",
            agentId = "a-1",
            text = "привет",
            attachments = listOf(uploaded("l-1"), pending("l-2")),
            updatedAt = 10,
        )

        val draft = result["s-1"]!!
        assertEquals("s-1", draft.sessionId)
        assertEquals("a-1", draft.agentId)
        assertEquals("привет", draft.text)
        assertEquals(10L, draft.updatedAt)
        assertEquals(listOf("l-1", "l-2"), draft.attachments.map { it.localId })
    }

    @Test
    fun `restore marks uploads with a file id as finished and keeps pending ones uploading`() {
        val result = emptyMap<String, Draft>().withRestored(
            key = "s-1",
            agentId = "a-1",
            text = "",
            attachments = listOf(uploaded("l-1"), pending("l-2")),
            updatedAt = 10,
        )

        val attachments = result["s-1"]!!.attachments
        assertFalse(attachments.first { it.localId == "l-1" }.uploading)
        assertTrue(attachments.first { it.localId == "l-2" }.uploading)
    }

    @Test
    fun `restore removes the entry when the draft is empty`() {
        val before = mapOf("s-1" to Draft("s-1", "a-1", text = "старое", updatedAt = 1))

        val result = before.withRestored(
            key = "s-1",
            agentId = null,
            text = "   ",
            attachments = emptyList(),
            updatedAt = 10,
        )

        assertNull(result["s-1"])
        assertTrue(result.isEmpty())
    }

    @Test
    fun `restore keeps the existing agent id when none is passed`() {
        val before = mapOf("s-1" to Draft("s-1", "a-1", text = "старое", updatedAt = 1))

        val result = before.withRestored(
            key = "s-1",
            agentId = null,
            text = "новое",
            attachments = emptyList(),
            updatedAt = 10,
        )

        assertEquals("a-1", result["s-1"]?.agentId)
        assertEquals("новое", result["s-1"]?.text)
        assertEquals(10L, result["s-1"]?.updatedAt)
    }

    @Test
    fun `move changes the key and the draft session id`() {
        val before = mapOf("draft:a-1" to Draft("draft:a-1", "a-1", text = "привет", updatedAt = 1))

        val result = before.withMoved("draft:a-1", "s-1", updatedAt = 5)

        assertNull(result["draft:a-1"])
        val moved = result["s-1"]!!
        assertEquals("s-1", moved.sessionId)
        assertEquals("a-1", moved.agentId)
        assertEquals("привет", moved.text)
        assertEquals(5L, moved.updatedAt)
    }

    @Test
    fun `move from a missing key changes nothing`() {
        val before = mapOf("s-1" to Draft("s-1", "a-1", text = "привет", updatedAt = 1))

        assertEquals(before, before.withMoved("draft:a-1", "s-2", updatedAt = 5))
    }

    @Test
    fun `move removes an empty draft`() {
        val before = mapOf("draft:a-1" to Draft("draft:a-1", "a-1", text = "  ", updatedAt = 1))

        val result = before.withMoved("draft:a-1", "s-1", updatedAt = 5)

        assertTrue(result.isEmpty())
    }

    @Test
    fun `move merges into an existing target keeping attachments without duplicate local ids`() {
        val before = mapOf(
            "draft:a-1" to Draft(
                sessionId = "draft:a-1",
                agentId = "a-1",
                text = "новое",
                attachments = listOf(uploaded("l-1"), uploaded("l-2")),
                updatedAt = 1,
            ),
            "s-1" to Draft(
                sessionId = "s-1",
                agentId = "a-0",
                text = "старое",
                attachments = listOf(uploaded("l-1"), uploaded("l-3")),
                updatedAt = 7,
            ),
        )

        val result = before.withMoved("draft:a-1", "s-1", updatedAt = 5)

        val merged = result["s-1"]!!
        assertNull(result["draft:a-1"])
        assertEquals("s-1", merged.sessionId)
        assertEquals("новое", merged.text)
        assertEquals("a-1", merged.agentId)
        assertEquals(7L, merged.updatedAt)
        assertEquals(listOf("l-1", "l-3", "l-2"), merged.attachments.map { it.localId })
    }

    @Test
    fun `move keeps the target text when the moving text is blank`() {
        val before = mapOf(
            "draft:a-1" to Draft("draft:a-1", "a-1", text = "  ", attachments = listOf(uploaded("l-2")), updatedAt = 1),
            "s-1" to Draft("s-1", "a-1", text = "старое", updatedAt = 7),
        )

        val result = before.withMoved("draft:a-1", "s-1", updatedAt = 5)

        assertEquals("старое", result["s-1"]?.text)
        assertEquals(listOf("l-2"), result["s-1"]?.attachments?.map { it.localId })
    }

    @Test
    fun `move keeps the moving agent id or falls back to the target one`() {
        val before = mapOf(
            "draft:a-1" to Draft("draft:a-1", null, text = "новое", updatedAt = 1),
            "s-1" to Draft("s-1", "a-0", text = "старое", updatedAt = 7),
        )

        val result = before.withMoved("draft:a-1", "s-1", updatedAt = 5)

        assertEquals("a-0", result["s-1"]?.agentId)
    }

    @Test
    fun `attachment patch finds the draft after its key moved`() {
        val before = mapOf("draft:a-1" to Draft("draft:a-1", "a-1", attachments = listOf(uploaded("l-1")), updatedAt = 1))
            .withMoved("draft:a-1", "s-1", updatedAt = 2)

        val result = before.withAttachmentPatched("l-1") { it.copy(fileId = "agf_done", uploading = false) }

        assertFalse(result.containsKey("draft:a-1"))
        val attachment = result["s-1"]!!.attachments.single()
        assertEquals("agf_done", attachment.fileId)
        assertFalse(attachment.uploading)
    }

    @Test
    fun `attachment patch touches only the matching attachment`() {
        val before = mapOf(
            "s-1" to Draft("s-1", "a-1", attachments = listOf(uploaded("l-1"), uploaded("l-2")), updatedAt = 1),
            "s-2" to Draft("s-2", "a-1", attachments = listOf(uploaded("l-3")), updatedAt = 1),
        )

        val result = before.withAttachmentPatched("l-2") { it.copy(uploading = false) }

        assertEquals(listOf(true, false), result["s-1"]!!.attachments.map { it.uploading })
        assertEquals(listOf(true), result["s-2"]!!.attachments.map { it.uploading })
    }

    @Test
    fun `attachment patch is ignored when no draft has the attachment`() {
        val before = mapOf("s-1" to Draft("s-1", "a-1", attachments = listOf(uploaded("l-1")), updatedAt = 1))

        assertEquals(before, before.withAttachmentPatched("missing") { it.copy(uploading = false) })
    }
}
