package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Выбор экрана пустого чата — чистая функция: по нему видно, когда показать героя с подсказками,
 * когда разделы черновика с недавними, а когда плейсхолдер.
 */
class EmptyChatModeTest {

    private fun mode(
        isEmpty: Boolean = true,
        isDraft: Boolean = true,
        closed: Boolean = false,
        hasGreeting: Boolean = false,
        hasStarters: Boolean = false,
        startersPending: Boolean = false,
        sessionsLoading: Boolean = false,
        sessionsError: Boolean = false,
        hasRecents: Boolean = false,
    ): EmptyChatMode? = emptyChatMode(
        isEmpty = isEmpty,
        isDraft = isDraft,
        closed = closed,
        hasGreeting = hasGreeting,
        hasStarters = hasStarters,
        startersPending = startersPending,
        sessionsLoading = sessionsLoading,
        sessionsError = sessionsError,
        hasRecents = hasRecents,
    )

    @Test
    fun `not empty renders the thread`() {
        assertNull(mode(isEmpty = false, hasGreeting = true, hasStarters = true))
        assertNull(mode(isEmpty = false, isDraft = false, hasRecents = true))
        assertNull(mode(isEmpty = false, closed = true))
    }

    @Test
    fun `waiting for starters renders nothing instead of a placeholder`() {
        assertNull(mode(isDraft = false, startersPending = true))
        assertNull(mode(isDraft = true, startersPending = true))
    }

    @Test
    fun `existing empty session with greeting only shows starters`() {
        assertEquals(
            EmptyChatMode.StartersOnly,
            mode(isDraft = false, hasGreeting = true),
        )
    }

    @Test
    fun `existing empty session with starters shows starters`() {
        assertEquals(
            EmptyChatMode.StartersOnly,
            mode(isDraft = false, hasGreeting = true, hasStarters = true),
        )
        assertEquals(
            EmptyChatMode.StartersOnly,
            mode(isDraft = false, hasStarters = true),
        )
    }

    @Test
    fun `existing empty greeting-only closed session shows placeholder`() {
        assertEquals(
            EmptyChatMode.Placeholder,
            mode(isDraft = false, hasGreeting = true, closed = true),
        )
        assertEquals(
            EmptyChatMode.Placeholder,
            mode(isDraft = false, hasGreeting = true, hasStarters = true, closed = true),
        )
    }

    @Test
    fun `draft with recent sessions shows sections`() {
        assertEquals(
            EmptyChatMode.Sections,
            mode(isDraft = true, hasRecents = true),
        )
        assertEquals(
            EmptyChatMode.Sections,
            mode(
                isDraft = true,
                hasRecents = true,
                hasGreeting = true,
                hasStarters = true,
            ),
        )
    }

    @Test
    fun `draft with sessions loading or error shows sections even before rows arrive`() {
        assertEquals(
            EmptyChatMode.Sections,
            mode(isDraft = true, sessionsLoading = true),
        )
        assertEquals(
            EmptyChatMode.Sections,
            mode(isDraft = true, sessionsError = true),
        )
    }

    @Test
    fun `draft with loaded empty sessions and starters shows starters`() {
        assertEquals(
            EmptyChatMode.StartersOnly,
            mode(isDraft = true, hasGreeting = true, hasStarters = true),
        )
        assertEquals(
            EmptyChatMode.StartersOnly,
            mode(isDraft = true, hasStarters = true),
        )
    }

    @Test
    fun `draft with no content settles to placeholder`() {
        assertEquals(
            EmptyChatMode.Placeholder,
            mode(isDraft = true),
        )
    }

    @Test
    fun `draft without sessions and greeting only shows starters`() {
        assertEquals(
            EmptyChatMode.StartersOnly,
            mode(isDraft = true, hasGreeting = true),
        )
    }

    @Test
    fun `closed draft shows placeholder even while starters are pending`() {
        assertEquals(
            EmptyChatMode.Placeholder,
            mode(isDraft = true, closed = true, startersPending = true, hasRecents = true),
        )
    }
}
