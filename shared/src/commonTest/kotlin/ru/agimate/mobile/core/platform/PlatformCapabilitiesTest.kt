package ru.agimate.mobile.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlatformCapabilitiesTest {

    @Test
    fun `desktop enables views and html preview without changing other capabilities`() {
        val desktop = PlatformCapabilities.Desktop
        assertTrue(desktop.agentViews)
        assertTrue(desktop.inlineViews)
        assertTrue(desktop.htmlPreview)
        assertEquals(
            PlatformCapabilities(
                push = false,
                agentViews = true,
                inlineViews = true,
                htmlPreview = true,
                photoCapture = false,
                filePicker = true,
                shareSheet = false,
                clipboard = true,
                browserAuth = true,
                appLink = false,
                blurEffects = true,
                twoPane = true,
            ),
            desktop,
        )
    }

    @Test
    fun `android and ios keep system html opening and existing capabilities`() {
        assertFalse(PlatformCapabilities.Android.htmlPreview)
        assertFalse(PlatformCapabilities.Ios.htmlPreview)
        assertEquals(
            PlatformCapabilities(
                push = true,
                agentViews = true,
                inlineViews = true,
                htmlPreview = false,
                photoCapture = true,
                filePicker = true,
                shareSheet = true,
                clipboard = true,
                browserAuth = true,
                appLink = true,
                blurEffects = true,
                twoPane = false,
            ),
            PlatformCapabilities.Android,
        )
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
}
