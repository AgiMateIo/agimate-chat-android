package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.agimate.mobile.data.drafts.Draft
import ru.agimate.mobile.data.drafts.DraftStore
import ru.agimate.mobile.data.webchat.ChatSession
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Правило выбора стартовой сессии и разрешение входа: чистые функции, без Android.
 */
class ChatStartSelectionTest {

    private val now = Instant.parse("2026-12-18T12:00:00Z")
    private val agentId = "agent-1"

    private fun session(
        id: String,
        lastActivityAt: Instant? = now - 60.seconds,
        closedAt: Instant? = null,
        unreadCount: Long = 0,
    ) = ChatSession(
        sessionId = id,
        agentId = agentId,
        connectorCode = "WEBCHAT",
        parentSessionId = null,
        title = null,
        lastActivityAt = lastActivityAt,
        closedAt = closedAt,
        createdAt = lastActivityAt,
        unreadCount = unreadCount,
        preview = null,
        isRunning = false,
    )

    private fun draft(
        sessionId: String,
        agentId: String? = this.agentId,
        text: String = "hello",
        updatedAt: Long = 1L,
    ) = Draft(
        sessionId = sessionId,
        agentId = agentId,
        text = text,
        updatedAt = updatedAt,
    )

    private fun drafts(vararg drafts: Draft): Map<String, Draft> =
        drafts.associateBy { it.sessionId }

    // --- isStale ---

    @Test
    fun `session without last activity is stale`() {
        assertTrue(session("s", lastActivityAt = null).isStale(now))
    }

    @Test
    fun `session exactly one hour old is not stale`() {
        assertFalse(session("s", lastActivityAt = now - (60 * 60 * 1000L).milliseconds).isStale(now))
    }

    @Test
    fun `session one hour and one millisecond old is stale`() {
        assertTrue(session("s", lastActivityAt = now - (60 * 60 * 1000L + 1).milliseconds).isStale(now))
    }

    // --- chooseChatStart: sessions only ---

    @Test
    fun `no sessions and no drafts starts a draft`() {
        assertEquals(
            ChatStartTarget.Draft,
            chooseChatStart(emptyList(), emptyMap(), agentId, now),
        )
    }

    @Test
    fun `newest fresh session wins`() {
        val sessions = listOf(
            session("newest", lastActivityAt = now - 1.minutes),
            session("older", lastActivityAt = now - 10.minutes),
        )

        assertEquals(
            ChatStartTarget.Session("newest"),
            chooseChatStart(sessions, emptyMap(), agentId, now),
        )
    }

    @Test
    fun `newest stale with another unread picks first unread in server order`() {
        val staleAt = now - (60 * 60 * 1000L + 1).milliseconds
        val sessions = listOf(
            session("newest", lastActivityAt = staleAt),
            session("read-later", lastActivityAt = now - 2.hours),
            session("unread-first", lastActivityAt = now - 3.hours, unreadCount = 2),
            session("unread-second", lastActivityAt = now - 4.hours, unreadCount = 1),
        )

        assertEquals(
            ChatStartTarget.Session("unread-first"),
            chooseChatStart(sessions, emptyMap(), agentId, now),
        )
    }

    @Test
    fun `newest stale with no unread starts a draft`() {
        val staleAt = now - (60 * 60 * 1000L + 1).milliseconds
        val sessions = listOf(
            session("newest", lastActivityAt = staleAt),
            session("older", lastActivityAt = now - 2.hours),
        )

        assertEquals(
            ChatStartTarget.Draft,
            chooseChatStart(sessions, emptyMap(), agentId, now),
        )
    }

    @Test
    fun `stale threshold honors custom staleMillis`() {
        val sessions = listOf(
            session("newest", lastActivityAt = now - (5_000).milliseconds),
        )

        assertEquals(
            ChatStartTarget.Draft,
            chooseChatStart(sessions, emptyMap(), agentId, now, staleMillis = 4_999),
        )
        assertEquals(
            ChatStartTarget.Session("newest"),
            chooseChatStart(sessions, emptyMap(), agentId, now, staleMillis = 5_000),
        )
    }

    // --- chooseChatStart: drafts ---

    @Test
    fun `nonempty synthetic draft wins over fresh session`() {
        val sessions = listOf(session("fresh"))
        val syntheticKey = DraftStore.draftKey(agentId)

        assertEquals(
            ChatStartTarget.Draft,
            chooseChatStart(
                sessions,
                drafts(draft(syntheticKey)),
                agentId,
                now,
            ),
        )
    }

    @Test
    fun `session draft wins over fresh session`() {
        val sessions = listOf(session("fresh"))

        assertEquals(
            ChatStartTarget.Session("fresh"),
            chooseChatStart(
                sessions,
                drafts(draft("fresh", updatedAt = 5L)),
                agentId,
                now,
            ),
        )
    }

    @Test
    fun `freshest draft by updatedAt wins between synthetic and session draft`() {
        val sessions = listOf(session("fresh"))
        val syntheticKey = DraftStore.draftKey(agentId)
        val olderSynthetic = draft(syntheticKey, updatedAt = 10L)
        val newerSession = draft("fresh", updatedAt = 20L)
        val newerSynthetic = draft(syntheticKey, updatedAt = 20L)
        val olderSession = draft("fresh", updatedAt = 10L)

        assertEquals(
            ChatStartTarget.Session("fresh"),
            chooseChatStart(sessions, drafts(olderSynthetic, newerSession), agentId, now),
        )
        assertEquals(
            ChatStartTarget.Draft,
            chooseChatStart(sessions, drafts(newerSynthetic, olderSession), agentId, now),
        )
    }

    @Test
    fun `tied draft timestamps prefer synthetic`() {
        val sessions = listOf(session("fresh"))
        val syntheticKey = DraftStore.draftKey(agentId)

        assertEquals(
            ChatStartTarget.Draft,
            chooseChatStart(
                sessions,
                drafts(
                    draft(syntheticKey, updatedAt = 10L),
                    draft("fresh", updatedAt = 10L),
                ),
                agentId,
                now,
            ),
        )
    }

    @Test
    fun `empty draft is ignored`() {
        val sessions = listOf(session("fresh"))
        val syntheticKey = DraftStore.draftKey(agentId)

        assertEquals(
            ChatStartTarget.Session("fresh"),
            chooseChatStart(
                sessions,
                drafts(draft(syntheticKey, text = "   ", updatedAt = 100L)),
                agentId,
                now,
            ),
        )
    }

    @Test
    fun `draft of another agent is ignored`() {
        val sessions = listOf(session("fresh"))
        val syntheticKey = DraftStore.draftKey(agentId)

        assertEquals(
            ChatStartTarget.Session("fresh"),
            chooseChatStart(
                sessions,
                drafts(
                    draft(syntheticKey, agentId = "agent-2", updatedAt = 100L),
                    draft("fresh", agentId = "agent-2", updatedAt = 100L),
                ),
                agentId,
                now,
            ),
        )
    }

    @Test
    fun `loaded closed session draft is ignored`() {
        val sessions = listOf(
            session("fresh"),
            session("closed", closedAt = now - 1.days),
        )

        assertEquals(
            ChatStartTarget.Session("fresh"),
            chooseChatStart(
                sessions,
                drafts(draft("closed", updatedAt = 100L)),
                agentId,
                now,
            ),
        )
    }

    @Test
    fun `draft for session outside first page picks that session over fresh session`() {
        val sessions = listOf(session("fresh"))

        assertEquals(
            ChatStartTarget.Session("off-page"),
            chooseChatStart(
                sessions,
                drafts(draft("off-page", updatedAt = 100L)),
                agentId,
                now,
            ),
        )
    }

    // --- initialChatTarget ---

    @Test
    fun `explicit route session wins over saved active id and resolved flag`() {
        val entry = ChatEntry(
            routeSessionId = "route",
            routeNew = true,
            savedActiveId = "saved",
            savedResolved = true,
        )

        assertEquals(ChatStartTarget.Session("route"), initialChatTarget(entry))
    }

    @Test
    fun `blank route session falls back to saved active id`() {
        val entry = ChatEntry(
            routeSessionId = "  ",
            routeNew = true,
            savedActiveId = "saved",
            savedResolved = true,
        )

        assertEquals(ChatStartTarget.Session("saved"), initialChatTarget(entry))
    }

    @Test
    fun `saved active id wins over route new`() {
        val entry = ChatEntry(
            routeSessionId = null,
            routeNew = true,
            savedActiveId = "saved",
            savedResolved = false,
        )

        assertEquals(ChatStartTarget.Session("saved"), initialChatTarget(entry))
    }

    @Test
    fun `saved resolved without active id starts a draft`() {
        val entry = ChatEntry(
            routeSessionId = null,
            routeNew = false,
            savedActiveId = null,
            savedResolved = true,
        )

        assertEquals(ChatStartTarget.Draft, initialChatTarget(entry))
    }

    @Test
    fun `route new starts a draft`() {
        val entry = ChatEntry(
            routeSessionId = null,
            routeNew = true,
            savedActiveId = null,
            savedResolved = false,
        )

        assertEquals(ChatStartTarget.Draft, initialChatTarget(entry))
    }

    @Test
    fun `nothing explicit needs sessions resolution`() {
        val entry = ChatEntry(
            routeSessionId = null,
            routeNew = false,
            savedActiveId = null,
            savedResolved = false,
        )

        assertNull(initialChatTarget(entry))
    }
}
