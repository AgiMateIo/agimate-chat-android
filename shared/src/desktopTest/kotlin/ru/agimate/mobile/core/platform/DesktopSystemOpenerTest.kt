package ru.agimate.mobile.core.platform

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopSystemOpenerTest {

    private val linuxCommands = listOf(
        listOf("xdg-open", "https://example.com"),
        listOf("gio", "open", "https://example.com"),
    )

    @Test
    fun `linux tries xdg-open first and stops after success`() = runTest {
        val attempted = mutableListOf<List<String>>()
        var desktopAttempted = false
        val result = DesktopSystemOpener.open(
            desktop = { desktopAttempted = true },
            linuxCommands = linuxCommands,
            isLinux = true,
            runCommand = { command ->
                attempted += command
                command.first() == "xdg-open"
            },
        )
        assertTrue(result)
        assertFalse(desktopAttempted)
        assertEquals(listOf("xdg-open"), attempted.map { it.first() })
    }

    @Test
    fun `linux falls back to gio and then desktop`() = runTest {
        val attempted = mutableListOf<List<String>>()
        var desktopAttempted = false
        val result = DesktopSystemOpener.open(
            desktop = { desktopAttempted = true },
            linuxCommands = linuxCommands,
            isLinux = true,
            runCommand = { command ->
                attempted += command
                false
            },
        )
        assertTrue(result)
        assertTrue(desktopAttempted)
        assertEquals(listOf("xdg-open", "gio"), attempted.map { it.first() })
    }

    @Test
    fun `linux returns false when commands and desktop fail`() = runTest {
        val result = DesktopSystemOpener.open(
            desktop = { error("desktop unavailable") },
            linuxCommands = linuxCommands,
            isLinux = true,
            runCommand = { false },
        )
        assertFalse(result)
    }

    @Test
    fun `non linux uses only desktop`() = runTest {
        val attempted = mutableListOf<List<String>>()
        var desktopAttempted = false
        val success = DesktopSystemOpener.open(
            desktop = { desktopAttempted = true },
            linuxCommands = linuxCommands,
            isLinux = false,
            runCommand = { attempted += it; true },
        )
        assertTrue(success)
        assertTrue(desktopAttempted)
        assertTrue(attempted.isEmpty())
    }

    @Test
    fun `non linux desktop failure returns false without linux commands`() = runTest {
        val attempted = mutableListOf<List<String>>()
        val result = DesktopSystemOpener.open(
            desktop = { error("desktop unavailable") },
            linuxCommands = linuxCommands,
            isLinux = false,
            runCommand = { attempted += it; true },
        )
        assertFalse(result)
        assertTrue(attempted.isEmpty())
    }
}
