package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.drafts.Draft
import ru.agimate.mobile.data.drafts.DraftStore
import ru.agimate.mobile.data.webchat.ChatSession
import kotlin.time.Instant

class ChatEntryResolverTest {

    private val now = Instant.parse("2026-12-18T12:00:00Z")

    private fun session(
        id: String,
        activity: Instant? = now,
        unread: Long = 0,
    ) = ChatSession(
        sessionId = id,
        agentId = "a1",
        connectorCode = "webchat",
        parentSessionId = null,
        title = null,
        lastActivityAt = activity,
        closedAt = null,
        createdAt = null,
        unreadCount = unread,
        preview = null,
        isRunning = false,
    )

    private fun loaded(vararg sessions: ChatSession) = ChatSessionsState(
        sessions = sessions.toList(),
        loaded = true,
        endReached = true,
    )

    @Test
    fun `returns null while the first page has not loaded`() {
        val resolver = ChatEntryResolver()

        assertNull(resolver.decide(ChatSessionsState(loading = true), emptyMap(), "a1", now))
        assertNull(
            resolver.decide(
                ChatSessionsState(loading = true, sessions = listOf(session("s1"))),
                emptyMap(),
                "a1",
                now,
            )
        )
    }

    @Test
    fun `decides once on the first loaded state`() {
        val resolver = ChatEntryResolver()

        assertEquals(
            ChatStartTarget.Session("s1"),
            resolver.decide(loaded(session("s1")), emptyMap(), "a1", now),
        )
        assertNull(
            "повторное решение не должно перетирать уже открытый разговор",
            resolver.decide(loaded(session("s2"), session("s1")), emptyMap(), "a1", now),
        )
    }

    @Test
    fun `live row changes after the decision return null`() {
        val resolver = ChatEntryResolver()
        assertEquals(
            ChatStartTarget.Session("s1"),
            resolver.decide(loaded(session("s1")), emptyMap(), "a1", now),
        )

        assertNull(resolver.decide(loaded(session("s2")), emptyMap(), "a1", now))
        assertNull(resolver.decide(loaded(), emptyMap(), "a1", now))
    }

    @Test
    fun `empty first page resolves to a draft`() {
        val resolver = ChatEntryResolver()

        assertEquals(ChatStartTarget.Draft, resolver.decide(loaded(), emptyMap(), "a1", now))
    }

    @Test
    fun `first page error then retry loaded resolves once`() {
        val resolver = ChatEntryResolver()

        val failed = ChatSessionsState(loading = false, loaded = false, error = uiText("boom"))
        assertNull(resolver.decide(failed, emptyMap(), "a1", now))

        val withDraft = mapOf(
            DraftStore.draftKey("a1") to Draft(
                sessionId = DraftStore.draftKey("a1"),
                agentId = "a1",
                text = "черновик",
                updatedAt = 1,
            )
        )
        assertEquals(
            ChatStartTarget.Draft,
            resolver.decide(loaded(session("s1")), withDraft, "a1", now),
        )
        assertNull(
            resolver.decide(loaded(session("s2")), withDraft, "a1", now),
        )
    }
}
