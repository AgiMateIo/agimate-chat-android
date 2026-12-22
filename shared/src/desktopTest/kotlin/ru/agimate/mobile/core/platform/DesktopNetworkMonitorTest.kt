package ru.agimate.mobile.core.platform

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopNetworkMonitorTest {

    @Test
    fun `emits only when connectivity returns after an outage`() = runTest {
        var online = false
        val monitor = DesktopNetworkMonitor(backgroundScope, { online }, pollMillis = 100)
        val first = async { monitor.becameAvailable.first() }
        val second = async { monitor.becameAvailable.drop(1).first() }

        advanceTimeBy(250)
        runCurrent()
        assertFalse(first.isCompleted)

        online = true
        advanceTimeBy(150)
        runCurrent()
        withTimeout(1_000) { first.await() }

        // Обратный переход true→false не эмитит; повторный false→true снова эмитит.
        online = false
        advanceTimeBy(200)
        runCurrent()
        assertFalse(second.isCompleted)

        online = true
        advanceTimeBy(150)
        runCurrent()
        withTimeout(1_000) { second.await() }
    }

    @Test
    fun `starts from connected without emitting until an outage`() = runTest {
        var online = true
        val monitor = DesktopNetworkMonitor(backgroundScope, { online }, pollMillis = 100)
        val event = async { monitor.becameAvailable.first() }

        advanceTimeBy(250)
        runCurrent()
        assertFalse(event.isCompleted)

        // true→false молчит.
        online = false
        advanceTimeBy(250)
        runCurrent()
        assertFalse(event.isCompleted)

        online = true
        advanceTimeBy(150)
        runCurrent()
        withTimeout(1_000) { event.await() }
    }

    @Test
    fun `probe failure is treated as offline`() = runTest {
        var online = true
        var failing = false
        val monitor = DesktopNetworkMonitor(
            scope = backgroundScope,
            probe = {
                if (failing) error("probe failed")
                online
            },
            pollMillis = 100,
        )
        val event = async { monitor.becameAvailable.first() }

        advanceTimeBy(150)
        runCurrent()
        assertFalse(event.isCompleted)

        // Сбой probe не роняет корутину и читается как offline, без эмита.
        failing = true
        advanceTimeBy(200)
        runCurrent()
        assertFalse(event.isCompleted)

        // Восстановление probe после сбоя — переход offline→online, событие приходит.
        failing = false
        advanceTimeBy(150)
        runCurrent()
        withTimeout(1_000) { event.await() }
    }

    @Test
    fun `cancelling the scope stops polling`() = runTest {
        var probes = 0
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        DesktopNetworkMonitor(scope, { probes++; true }, pollMillis = 100)

        advanceTimeBy(250)
        runCurrent()
        val probesBeforeCancel = probes
        assertTrue(probesBeforeCancel > 0)

        scope.cancel()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(probesBeforeCancel, probes)
    }
}
