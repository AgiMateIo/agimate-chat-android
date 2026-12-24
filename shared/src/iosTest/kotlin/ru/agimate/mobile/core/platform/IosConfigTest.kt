package ru.agimate.mobile.core.platform

import ru.agimate.mobile.app.IosBuildInfo
import ru.agimate.mobile.app.iosAppConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosConfigTest {

    @Test
    fun `prod config uses https origins and disables override`() {
        val config = iosAppConfig(dev = false, versionName = "1.2.3")
        assertFalse(config.debug)
        assertEquals("https://api.agimate.io", config.apiOrigin)
        assertEquals("https://www.agimate.io", config.siteOrigin)
        assertFalse(config.allowOriginOverride)
        assertFalse(config.useAppLink)
        assertEquals("", config.rustoreProjectId)
        assertEquals("1.2.3", config.appVersionName)
    }

    @Test
    fun `dev config points to localhost and allows override`() {
        val config = iosAppConfig(dev = true, versionName = "1.2.3")
        assertTrue(config.debug)
        assertEquals("http://localhost:8000", config.apiOrigin)
        assertEquals("http://localhost:3000", config.siteOrigin)
        assertTrue(config.allowOriginOverride)
        assertFalse(config.useAppLink)
        assertEquals("", config.rustoreProjectId)
        assertEquals("1.2.3", config.appVersionName)
    }

    @Test
    fun `ios capabilities match plan`() {
        assertEquals(
            PlatformCapabilities(
                push = false,
                agentViews = true,
                inlineViews = true,
                htmlPreview = false,
                photoCapture = true,
                filePicker = true,
                shareSheet = true,
                clipboard = true,
                browserAuth = true,
                appLink = false,
                blurEffects = true,
                twoPane = false,
            ),
            PlatformCapabilities.Ios,
        )
    }

    @Test
    fun `build info version is generated`() {
        assertTrue(IosBuildInfo.VERSION_NAME.isNotBlank())
    }
}
