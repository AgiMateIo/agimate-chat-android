package ru.agimate.mobile

import platform.Foundation.NSProcessInfo
import kotlin.test.Test
import kotlin.test.assertTrue

class IosTargetTest {
    @Test
    fun `ios simulator test binary runs with Foundation linked`() {
        assertTrue(NSProcessInfo.processInfo.processName.isNotEmpty())
    }
}
