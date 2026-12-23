package ru.agimate.mobile.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TwoPaneNavigationTest {

    @Test
    fun `active agent is read only from chat route`() {
        assertEquals("a1", activeAgentIdOf(Routes.CHAT, "a1"))
        assertNull(activeAgentIdOf(Routes.CHAT, null))
        assertNull(activeAgentIdOf(Routes.CHAT, " "))
        assertNull(activeAgentIdOf(Routes.PROFILE, "a1"))
        assertNull(activeAgentIdOf(null, "a1"))
    }

    @Test
    fun `clicking the active agent is a no-op`() {
        assertNull(leftPaneNavigation(Routes.CHAT, "a1", true, LeftPaneTarget.Agent("a1", "A", true)))
    }

    @Test
    fun `clicking another agent opens its chat`() {
        assertEquals(
            Routes.chat(agentId = "b2", agentName = "Б", agentEnabled = false),
            leftPaneNavigation(Routes.CHAT, "a1", true, LeftPaneTarget.Agent("b2", "Б", false)),
        )
    }

    @Test
    fun `sending blocks every left-pane action`() {
        assertNull(leftPaneNavigation(Routes.CHAT, "a1", false, LeftPaneTarget.Agent("b2", "Б", true)))
        assertNull(leftPaneNavigation(Routes.CHAT, "a1", false, LeftPaneTarget.Profile))
        assertNull(leftPaneNavigation(Routes.CHAT, "a1", false, LeftPaneTarget.CreateAgent))
    }

    @Test
    fun `clicking the currently open screen is a no-op`() {
        assertNull(leftPaneNavigation(Routes.PROFILE, null, true, LeftPaneTarget.Profile))
        assertNull(leftPaneNavigation(Routes.CREATE_AGENT, null, true, LeftPaneTarget.CreateAgent))
    }

    @Test
    fun `left pane works before the right pane has a route`() {
        assertEquals(Routes.PROFILE, leftPaneNavigation(null, null, true, LeftPaneTarget.Profile))
        assertEquals(Routes.CREATE_AGENT, leftPaneNavigation(null, null, true, LeftPaneTarget.CreateAgent))
    }

    @Test
    fun `create agent opens from profile`() {
        assertEquals(
            Routes.CREATE_AGENT,
            leftPaneNavigation(Routes.PROFILE, null, true, LeftPaneTarget.CreateAgent),
        )
    }

    @Test
    fun `secondary screens open from the placeholder or from chat`() {
        assertEquals(Routes.PROFILE, leftPaneNavigation(Routes.WIDE_EMPTY, null, true, LeftPaneTarget.Profile))
        assertEquals(Routes.CREATE_AGENT, leftPaneNavigation(Routes.CHAT, "a1", true, LeftPaneTarget.CreateAgent))
        assertEquals(
            Routes.chat(agentId = "b2", agentName = "Б", agentEnabled = true),
            leftPaneNavigation(Routes.PROFILE, null, true, LeftPaneTarget.Agent("b2", "Б", true)),
        )
    }
}
