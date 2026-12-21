package ru.agimate.mobile.feature.sessions

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.MessagePreview

class SessionRowPreviewTest {

    private fun session(preview: MessagePreview?) = ChatSession(
        sessionId = "s1",
        agentId = "a1",
        connectorCode = "webchat",
        parentSessionId = null,
        title = "Title",
        lastActivityAt = null,
        closedAt = null,
        createdAt = null,
        unreadCount = 0,
        preview = preview,
        isRunning = false,
    )

    private fun preview(text: String?, fromAgent: Boolean, hasAttachments: Boolean) =
        MessagePreview(
            text = text,
            fromAgent = fromAgent,
            hasAttachments = hasAttachments,
            createdAt = null,
        )

    @Test
    fun `user preview is a message from the user`() {
        val preview = sessionRowPreview(
            session(preview("Hello", fromAgent = false, hasAttachments = false))
        )
        assertEquals(SessionRowPreview.Message("Hello", fromAgent = false), preview)
    }

    @Test
    fun `agent preview is a message from the agent`() {
        val preview = sessionRowPreview(
            session(preview("Hi there", fromAgent = true, hasAttachments = false))
        )
        assertEquals(SessionRowPreview.Message("Hi there", fromAgent = true), preview)
    }

    @Test
    fun `attachment-only preview is attached`() {
        val preview = sessionRowPreview(
            session(preview("   ", fromAgent = false, hasAttachments = true))
        )
        assertEquals(SessionRowPreview.Attached, preview)
    }

    @Test
    fun `absent preview is empty`() {
        assertEquals(SessionRowPreview.Empty, sessionRowPreview(session(null)))
    }

    @Test
    fun `blank text without attachments is empty`() {
        val preview = sessionRowPreview(
            session(preview("", fromAgent = true, hasAttachments = false))
        )
        assertEquals(SessionRowPreview.Empty, preview)
    }
}
