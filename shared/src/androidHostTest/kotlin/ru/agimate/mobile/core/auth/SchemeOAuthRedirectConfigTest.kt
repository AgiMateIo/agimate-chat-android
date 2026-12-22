package ru.agimate.mobile.core.auth

import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import ru.agimate.mobile.core.platform.AppConfig

class SchemeOAuthRedirectConfigTest {

    private fun appConfig(useAppLink: Boolean): AppConfig = AppConfig(
        debug = true,
        apiOrigin = "https://api.agimate.io",
        siteOrigin = "https://www.agimate.io",
        allowOriginOverride = false,
        useAppLink = useAppLink,
        rustoreProjectId = "",
        appVersionName = "0.1.0",
    )

    @Test
    fun `scheme redirect is used when useAppLink is false`(): Unit = runBlocking {
        val config = SchemeOAuthRedirectConfig(appConfig(useAppLink = false))

        assertEquals(AuthConfig.schemeRedirect, config.openRound())
        assertFalse(config.acceptsLoopbackRedirects)
    }

    @Test
    fun `app link redirect is used when useAppLink is true`(): Unit = runBlocking {
        val config = SchemeOAuthRedirectConfig(appConfig(useAppLink = true))

        assertEquals(AuthConfig.appLinkRedirect, config.openRound())
        assertFalse(config.acceptsLoopbackRedirects)
    }

    @Test
    fun `closeRound is a no-op and no callback is delivered`(): Unit = runBlocking {
        val config = SchemeOAuthRedirectConfig(appConfig(useAppLink = false))
        val first = config.openRound()

        config.closeRound()
        config.closeRound()

        assertEquals(first, config.openRound())
        assertFalse(config.acceptsLoopbackRedirects)
        val event = withTimeoutOrNull(50) { config.callbacks.firstOrNull() }
        assertNull(event)
    }
}
