package ru.agimate.mobile.app

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopConfigTest {

    @Test
    fun `prod config points at production with debug off and editable origin`() {
        val config = desktopAppConfig(dev = false, versionName = "0.5.0")
        assertEquals(false, config.debug)
        assertEquals("https://api.agimate.io", config.apiOrigin)
        assertEquals("https://www.agimate.io", config.siteOrigin)
        assertEquals(true, config.allowOriginOverride)
        assertEquals(false, config.useAppLink)
        assertEquals("", config.rustoreProjectId)
        assertEquals("0.5.0", config.appVersionName)
    }

    @Test
    fun `dev config points at localhost and enables debug and override`() {
        val config = desktopAppConfig(dev = true, versionName = "0.6.1")
        assertEquals(true, config.debug)
        assertEquals("http://localhost:8000", config.apiOrigin)
        assertEquals("http://localhost:3000", config.siteOrigin)
        assertEquals(true, config.allowOriginOverride)
        assertEquals(false, config.useAppLink)
        assertEquals("", config.rustoreProjectId)
        assertEquals("0.6.1", config.appVersionName)
    }
}
