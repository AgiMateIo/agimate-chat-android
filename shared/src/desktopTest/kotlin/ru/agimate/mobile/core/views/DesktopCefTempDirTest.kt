package ru.agimate.mobile.core.views

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopCefTempDirTest {

    @Test
    fun `temp dir always ends with slash`() {
        assertEquals("/tmp/agimate-cef-1/", withTrailingSlash("/tmp/agimate-cef-1"))
        assertEquals("/tmp/agimate-cef-1/", withTrailingSlash("/tmp/agimate-cef-1/"))
        assertEquals("/home/user/My Temp/", withTrailingSlash("/home/user/My Temp"))
    }

    @Test
    fun `non linux leaves environment untouched`() {
        val calls = mutableListOf<Pair<String, String>>()
        val result = prepareJcefTempDirForLinux(
            tempDir = "/tmp/agimate-cef-1",
            osName = "Mac OS X",
            setEnv = { name, value -> calls += name to value; true },
        )
        assertTrue(result)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `linux sets TMPDIR to private process dir with trailing slash`() {
        val calls = mutableListOf<Pair<String, String>>()
        val result = prepareJcefTempDirForLinux(
            tempDir = "/tmp/agimate-cef-1",
            osName = "Linux",
            setEnv = { name, value -> calls += name to value; true },
        )
        assertTrue(result)
        assertEquals(listOf("TMPDIR" to "/tmp/agimate-cef-1/"), calls)
    }

    @Test
    fun `linux keeps existing trailing slash`() {
        val calls = mutableListOf<Pair<String, String>>()
        val result = prepareJcefTempDirForLinux(
            tempDir = "/tmp/agimate-cef-1/",
            osName = "Linux",
            setEnv = { name, value -> calls += name to value; true },
        )
        assertTrue(result)
        assertEquals(listOf("TMPDIR" to "/tmp/agimate-cef-1/"), calls)
    }

    @Test
    fun `linux reports setenv failure`() {
        val result = prepareJcefTempDirForLinux(
            tempDir = "/tmp/agimate-cef-1",
            osName = "Linux",
            setEnv = { _, _ -> false },
        )
        assertFalse(result)
    }
}
