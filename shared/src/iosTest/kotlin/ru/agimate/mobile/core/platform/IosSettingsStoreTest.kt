package ru.agimate.mobile.core.platform

import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosSettingsStoreTest {

    @Test
    fun `string int long and bool round trip per file`() {
        val store = IosSettingsStore()
        val file = "iotest.${NSUUID().UUIDString}"
        try {
            store.putString(file, "s", "значение", sync = true)
            store.putInt(file, "i", 0) // ноль — валидное сохранённое значение
            store.putLong(file, "l", 9_000_000_000L)
            store.putBoolean(file, "b", true)
            assertEquals("значение", store.getString(file, "s"))
            assertEquals(0, store.getInt(file, "i", default = 7))
            assertEquals(42, store.getInt(file, "missing", default = 42))
            assertEquals(9_000_000_000L, store.getLong(file, "l"))
            assertTrue(store.getBoolean(file, "b"))
            store.remove(file, "s")
            assertNull(store.getString(file, "s"))
            store.clear(file)
            assertNull(store.getString(file, "missing"))
            assertFalse(store.getBoolean(file, "b"))
        } finally {
            store.clear(file)
        }
    }

    @Test
    fun `files are isolated and clear does not touch siblings`() {
        val store = IosSettingsStore()
        val first = "iotest.${NSUUID().UUIDString}"
        val second = "iotest.${NSUUID().UUIDString}"
        try {
            store.putString(first, "key", "first", sync = true)
            store.putString(second, "key", "second", sync = true)
            store.putString(first, "only_first", "yes")

            assertEquals("first", store.getString(first, "key"))
            assertEquals("second", store.getString(second, "key"))
            assertNull(store.getString(second, "only_first"))

            store.clear(first, sync = true)
            assertNull(store.getString(first, "key"))
            assertEquals("second", store.getString(second, "key"))
        } finally {
            store.clear(first)
            store.clear(second)
        }
    }
}
