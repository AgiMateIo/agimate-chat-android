package ru.agimate.mobile.core.network

import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.testing.InMemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OriginProviderTest {

    private fun config(
        apiOrigin: String = "https://api.agimate.io",
        allowOriginOverride: Boolean = true,
    ) = AppConfig(
        debug = true,
        apiOrigin = apiOrigin,
        siteOrigin = "https://agimate.io",
        allowOriginOverride = allowOriginOverride,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = "test",
    )

    private fun provider(
        settings: InMemorySettingsStore = InMemorySettingsStore(),
        config: AppConfig = config(),
    ) = OriginProvider(settings, config)

    @Test
    fun `without the override flag the store is neither read nor written`() {
        val settings = InMemorySettingsStore()
        settings.putString("agimate.origin", "origin", "http://stored.example")
        val provider = provider(settings, config(apiOrigin = "https://prod.example", allowOriginOverride = false))

        assertEquals("https://prod.example", provider.current)
        assertFalse(provider.override("http://10.0.2.2:8000"))
        assertEquals("http://stored.example", settings.getString("agimate.origin", "origin"))
        assertEquals("https://prod.example", provider.current)
    }

    @Test
    fun `stored origin is read and normalized when allowed`() {
        val settings = InMemorySettingsStore()
        settings.putString("agimate.origin", "origin", "10.0.2.2:8000/")
        val provider = provider(settings)

        assertEquals("http://10.0.2.2:8000", provider.current)
    }

    @Test
    fun `invalid stored origin falls back to the configured one`() {
        val settings = InMemorySettingsStore()
        settings.putString("agimate.origin", "origin", "ftp://bad")
        val provider = provider(settings, config(apiOrigin = "https://api.agimate.io"))

        assertEquals("https://api.agimate.io", provider.current)
    }

    @Test
    fun `override normalizes host port and trailing slashes`() {
        val settings = InMemorySettingsStore()
        val provider = provider(settings)

        assertTrue(provider.override("  10.0.2.2:8000///  "))
        assertEquals("http://10.0.2.2:8000", provider.current)
        assertEquals("http://10.0.2.2:8000", settings.getString("agimate.origin", "origin"))
        assertEquals("http://10.0.2.2:8000", provider.origin.value)
    }

    @Test
    fun `override drops default ports and keeps explicit ones`() {
        val provider = provider()

        assertTrue(provider.override("http://api.example:80"))
        assertEquals("http://api.example", provider.current)

        assertTrue(provider.override("https://api.example:443/"))
        assertEquals("https://api.example", provider.current)

        assertTrue(provider.override("https://api.example:8443/path"))
        assertEquals("https://api.example:8443", provider.current)
    }

    @Test
    fun `override rejects empty invalid and foreign-scheme values`() {
        val settings = InMemorySettingsStore()
        val provider = provider(settings, config(apiOrigin = "https://api.agimate.io"))

        listOf("", "   ", "/", "ftp://host", "http://", "http://host:notaport", "a b").forEach { raw ->
            assertFalse(provider.override(raw), "должно быть отвергнуто: $raw")
        }
        assertNull(settings.getString("agimate.origin", "origin"))
        assertEquals("https://api.agimate.io", provider.current)
    }

    @Test
    fun `reset removes the stored key and returns the configured origin`() {
        val settings = InMemorySettingsStore()
        val provider = provider(settings)
        provider.override("10.0.2.2:8000")

        provider.reset()

        assertNull(settings.getString("agimate.origin", "origin"))
        assertEquals("https://api.agimate.io", provider.current)
    }

    @Test
    fun `userBase controlBase and fileUrl follow the current origin`() {
        val provider = provider()
        provider.override("10.0.2.2:8000")

        assertEquals("http://10.0.2.2:8000/user", provider.userBase)
        assertEquals("http://10.0.2.2:8000/control", provider.controlBase)
        assertEquals(
            "http://10.0.2.2:8000/control/files/agf_1?exp=1&sig=x",
            provider.fileUrl("/files/agf_1?exp=1&sig=x"),
        )
        val presigned = "https://s3.cloud.ru/agimate-files/agf_1?X-Amz-Signature=deadbeef"
        assertEquals(presigned, provider.fileUrl(presigned))
    }
}
