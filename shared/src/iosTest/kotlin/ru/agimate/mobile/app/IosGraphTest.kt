package ru.agimate.mobile.app

import platform.Foundation.NSUserDefaults
import ru.agimate.mobile.core.platform.IosExternalActions
import ru.agimate.mobile.core.platform.PlatformCapabilities
import ru.agimate.mobile.core.realtime.IosRealtimeBridge
import ru.agimate.mobile.core.realtime.IosRealtimeBridgeFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class IosGraphTest {

    @Test
    fun `ios graph resolves permanent bindings`() {
        // Пустые токены: иначе SessionManager при создании графа пошёл бы за профилем в сеть.
        clearSuite("agimate.auth")
        clearSuite("agimate.language")
        val deps = IosPlatformDeps(iosAppConfig(false, "1.0.0"), FakeIosRealtimeBridgeFactory())
        val host = AppHost(deps)
        try {
            assertEquals(PlatformCapabilities.Ios, host.capabilities)
            assertSame(deps, host.deps)
            assertSame(deps.visibility, host.graph.visibility)
            assertNotNull(host.graph.localeProvider)
            assertNotNull(host.graph.timeFormat)
            assertNotNull(host.graph.motionScale)
            assertNotNull(host.graph.browserLauncher)
            assertIs<IosExternalActions>(host.graph.externalActions)
            assertNotNull(host.graph.appController)
        } finally {
            clearSuite("agimate.language")
            clearSuite("agimate.auth")
        }
    }

    private fun clearSuite(file: String) {
        val suite = "ru.agimate.$file"
        val defaults = NSUserDefaults(suiteName = suite)
        defaults.removePersistentDomainForName(suite)
        defaults.synchronize()
    }

    private class FakeIosRealtimeBridgeFactory : IosRealtimeBridgeFactory {
        override fun create(): IosRealtimeBridge = error("realtime bridge is not needed in graph test")
    }
}
