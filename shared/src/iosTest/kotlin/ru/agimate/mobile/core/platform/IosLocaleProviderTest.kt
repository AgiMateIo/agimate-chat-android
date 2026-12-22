package ru.agimate.mobile.core.platform

import platform.Foundation.NSArray
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.Foundation.arrayWithObject
import platform.Foundation.preferredLanguages
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosLocaleProviderTest {

    private val settings = IosSettingsStore()

    @AfterTest
    fun tearDown() {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.removeObjectForKey("AppleLanguages")
        defaults.synchronize()
        settings.clear("agimate.language", sync = true)
    }

    @Test
    fun `choose persists applies and clears language`() {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.removeObjectForKey("AppleLanguages")
        defaults.synchronize()
        val systemLanguages = defaults.arrayForKey("AppleLanguages")
        settings.clear("agimate.language", sync = true)
        val provider = IosLocaleProvider(settings)

        assertNull(provider.selected.value)
        assertTrue(provider.preferredTag.isNotBlank())
        assertTrue(provider.systemTags.isNotEmpty())

        assertEquals(false, provider.choose("ru"))
        assertEquals("ru", provider.selected.value)
        assertEquals("ru", settings.getString("agimate.language", "language"))
        assertEquals(listOf("ru"), defaults.arrayForKey("AppleLanguages"))

        assertEquals(false, provider.choose(null))
        assertNull(provider.selected.value)
        assertNull(settings.getString("agimate.language", "language"))
        // Ключ удалён из домена приложения: arrayForKey снова отдаёт системный список AppleLanguages.
        assertEquals(systemLanguages, defaults.arrayForKey("AppleLanguages"))
    }

    @Test
    fun `sync reads stored language and applies apple languages`() {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.removeObjectForKey("AppleLanguages")
        defaults.synchronize()
        val systemLanguages = defaults.arrayForKey("AppleLanguages")
        settings.clear("agimate.language", sync = true)
        settings.putString("agimate.language", "language", "en", sync = true)
        val provider = IosLocaleProvider(settings)
        assertEquals("en", provider.selected.value)

        settings.putString("agimate.language", "language", "ru", sync = true)
        provider.sync()
        assertEquals("ru", provider.selected.value)
        assertEquals(listOf("ru"), defaults.arrayForKey("AppleLanguages"))

        settings.remove("agimate.language", "language", sync = true)
        provider.sync()
        assertNull(provider.selected.value)
        assertEquals(systemLanguages, defaults.arrayForKey("AppleLanguages"))
    }

    @Test
    fun `unknown stored tag falls back to system`() {
        settings.clear("agimate.language", sync = true)
        settings.putString("agimate.language", "language", "xx", sync = true)
        val provider = IosLocaleProvider(settings)
        assertNull(provider.selected.value)
        assertTrue(provider.preferredTag.isNotBlank())
    }

    /**
     * Регрессия: сохранённый выбор переживает перезапуск через `AppleLanguages`, поэтому
     * закешированный на старте `preferredLanguages` выдавал бы выбранный язык за системный.
     * После `choose(null)` «как в системе» обязан вернуть настоящий системный тег.
     */
    @Test
    fun `choosing system after relaunch returns real system tag not stale stored language`() {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.removeObjectForKey("AppleLanguages")
        defaults.synchronize()
        val systemTag = NSLocale.preferredLanguages.firstOrNull() as? String
        assertTrue(!systemTag.isNullOrBlank())
        val chosen = if (systemTag.startsWith("ru")) "en" else "ru"

        try {
            defaults.setObject(NSArray.arrayWithObject(chosen), forKey = "AppleLanguages")
            defaults.synchronize()
            settings.clear("agimate.language", sync = true)
            settings.putString("agimate.language", "language", chosen, sync = true)

            val provider = IosLocaleProvider(settings)
            assertEquals(chosen, provider.selected.value)
            assertEquals(chosen, provider.preferredTag)

            assertEquals(false, provider.choose(null))
            assertNull(provider.selected.value)
            assertNull(settings.getString("agimate.language", "language"))
            assertEquals(systemTag, provider.preferredTag)
            assertNotEquals(chosen, provider.preferredTag)
        } finally {
            defaults.removeObjectForKey("AppleLanguages")
            defaults.synchronize()
            settings.clear("agimate.language", sync = true)
        }
    }

    @Test
    fun `removing AppleLanguages restores system preferred language in process`() {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.removeObjectForKey("AppleLanguages")
        defaults.synchronize()
        val systemTag = NSLocale.preferredLanguages.firstOrNull() as? String
        assertTrue(!systemTag.isNullOrBlank())
        val other = if (systemTag.startsWith("ru")) "en" else "ru"
        try {
            defaults.setObject(NSArray.arrayWithObject(other), forKey = "AppleLanguages")
            defaults.synchronize()
            assertEquals(other, NSLocale.preferredLanguages.firstOrNull() as? String)

            defaults.removeObjectForKey("AppleLanguages")
            defaults.synchronize()
            assertEquals(systemTag, NSLocale.preferredLanguages.firstOrNull() as? String)
        } finally {
            defaults.removeObjectForKey("AppleLanguages")
            defaults.synchronize()
        }
    }
}
