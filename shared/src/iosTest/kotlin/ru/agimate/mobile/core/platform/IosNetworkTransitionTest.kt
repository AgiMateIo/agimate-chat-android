package ru.agimate.mobile.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosNetworkTransitionTest {

    @Test
    fun `only offline to online transition emits availability`() {
        val tracker = NetworkAvailabilityTracker()
        assertFalse(tracker.onPath(true)) // первый статус — старт, не переход
        assertFalse(tracker.onPath(true))
        assertFalse(tracker.onPath(false))
        assertTrue(tracker.onPath(true))
        assertFalse(tracker.onPath(true))
    }

    @Test
    fun `series true false true emits exactly once`() {
        val tracker = NetworkAvailabilityTracker()
        val results = listOf(true, false, true).map { tracker.onPath(it) }
        assertEquals(listOf(false, false, true), results)
        assertEquals(1, results.count { it })
    }

    @Test
    fun `offline start then online emits`() {
        val tracker = NetworkAvailabilityTracker()
        assertFalse(tracker.onPath(false))
        assertFalse(tracker.onPath(false))
        assertTrue(tracker.onPath(true))
        assertFalse(tracker.onPath(true))
    }
}
