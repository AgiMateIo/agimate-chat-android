package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopCefTempDirTest {

    @Test
    fun `normalized temp dir always ends with slash`() {
        assertEquals("/tmp/", normalizedJcefTempDir(null))
        assertEquals("/tmp/", normalizedJcefTempDir(""))
        assertEquals("/tmp/", normalizedJcefTempDir("   "))
        assertEquals("/tmp/", normalizedJcefTempDir("/tmp"))
        assertEquals("/tmp/", normalizedJcefTempDir("/tmp/"))
        assertEquals("/var/tmp/", normalizedJcefTempDir("/var/tmp"))
        assertEquals("/home/user/My Temp/", normalizedJcefTempDir("/home/user/My Temp"))
    }

    @Test
    fun `non linux leaves environment untouched`() {
        val calls = mutableListOf<Pair<String, String>>()
        val result = prepareJcefTempDirForLinux(
            osName = "Mac OS X",
            current = "/tmp",
            setEnv = { name, value -> calls += name to value; true },
        )
        assertTrue(result)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `linux appends slash through setenv when missing`() {
        val calls = mutableListOf<Pair<String, String>>()
        val result = prepareJcefTempDirForLinux(
            osName = "Linux",
            current = "/tmp",
            setEnv = { name, value -> calls += name to value; true },
        )
        assertTrue(result)
        assertEquals(listOf("TMPDIR" to "/tmp/"), calls)
    }

    @Test
    fun `linux defaults to tmp with slash when TMPDIR is unset`() {
        val calls = mutableListOf<Pair<String, String>>()
        val result = prepareJcefTempDirForLinux(
            osName = "Linux",
            current = null,
            setEnv = { name, value -> calls += name to value; true },
        )
        assertTrue(result)
        assertEquals(listOf("TMPDIR" to "/tmp/"), calls)
    }

    @Test
    fun `linux keeps already normalized TMPDIR without calling setenv`() {
        val calls = mutableListOf<Pair<String, String>>()
        val result = prepareJcefTempDirForLinux(
            osName = "Linux",
            current = "/tmp/",
            setEnv = { name, value -> calls += name to value; true },
        )
        assertTrue(result)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `linux reports setenv failure`() {
        val result = prepareJcefTempDirForLinux(
            osName = "Linux",
            current = "/tmp",
            setEnv = { _, _ -> false },
        )
        assertFalse(result)
    }
}
