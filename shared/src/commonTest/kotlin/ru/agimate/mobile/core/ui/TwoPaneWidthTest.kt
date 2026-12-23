package ru.agimate.mobile.core.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TwoPaneWidthTest {

    @Test
    fun `desktop at threshold gets two panes`() {
        assertTrue(twoPaneLayoutAllowed(twoPane = true, widthDp = 840f))
    }

    @Test
    fun `one dp below threshold stays single pane`() {
        assertFalse(twoPaneLayoutAllowed(twoPane = true, widthDp = 839f))
    }

    @Test
    fun `capability off keeps single pane at any width`() {
        assertFalse(twoPaneLayoutAllowed(twoPane = false, widthDp = 1600f))
    }

    @Test
    fun `layout stays put while a message is sending`() {
        assertTrue(resolveWideLayout(current = true, target = false, canNavigateAway = false))
        assertFalse(resolveWideLayout(current = false, target = true, canNavigateAway = false))
    }

    @Test
    fun `layout follows the threshold once nothing is sending`() {
        assertFalse(resolveWideLayout(current = true, target = false, canNavigateAway = true))
        assertTrue(resolveWideLayout(current = false, target = true, canNavigateAway = true))
    }
}
