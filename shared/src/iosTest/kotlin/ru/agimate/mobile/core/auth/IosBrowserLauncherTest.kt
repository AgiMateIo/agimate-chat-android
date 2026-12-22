package ru.agimate.mobile.core.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.app.iosAppConfig
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.platform.IosBrowserLauncher
import ru.agimate.mobile.core.platform.IosUrlOpener
import ru.agimate.mobile.testing.InMemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosBrowserLauncherTest {

    private val authUrl =
        "https://api.agimate.io/user/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"
    private val devAuthUrl =
        "http://localhost:8000/user/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"

    private class FakeIosUrlOpener : IosUrlOpener {
        val opened = mutableListOf<String>()
        var result: Boolean = true

        override suspend fun open(url: String): Boolean {
            opened += url
            return result
        }
    }

    private class SessionRecorder {
        val sessions = mutableListOf<FakeIosAuthSession>()

        fun create(): FakeIosAuthSession = FakeIosAuthSession().also { sessions += it }
    }

    private fun launcher(
        allowOriginOverride: Boolean,
        coordinatorBuilder: (SessionRecorder) -> IosOAuthCoordinator,
        opener: FakeIosUrlOpener,
    ): Pair<IosBrowserLauncher, SessionRecorder> {
        val recorder = SessionRecorder()
        val config = iosAppConfig(dev = allowOriginOverride, versionName = "test")
        return IosBrowserLauncher(
            config = config,
            origins = OriginProvider(InMemorySettingsStore(), config),
            coordinator = coordinatorBuilder(recorder),
            urlOpener = opener,
        ) to recorder
    }

    @Test
    fun `insecure http url is rejected when origin override is disabled`() = runTest {
        val opener = FakeIosUrlOpener()
        val (launcher, recorder) = launcher(
            allowOriginOverride = false,
            coordinatorBuilder = { IosOAuthCoordinator({ it.create() }, Dispatchers.Unconfined, false) },
            opener = opener,
        )
        assertFalse(launcher.open(devAuthUrl, 0xFFFFFFFF.toInt(), 0))
        assertTrue(recorder.sessions.isEmpty())
        assertTrue(opener.opened.isEmpty())
    }

    @Test
    fun `auth url opens web authentication session instead of browser`() = runTest {
        val opener = FakeIosUrlOpener()
        val (launcher, recorder) = launcher(
            allowOriginOverride = false,
            coordinatorBuilder = { IosOAuthCoordinator({ it.create() }, Dispatchers.Unconfined, false) },
            opener = opener,
        )
        assertTrue(launcher.open(authUrl, 0xFFFFFFFF.toInt(), 0))
        val session = recorder.sessions.single()
        assertEquals(authUrl, session.startedUrl)
        assertEquals("agimate", session.callbackScheme)
        assertTrue(opener.opened.isEmpty())
    }

    @Test
    fun `failed auth session start reports false and does not open browser`() = runTest {
        val opener = FakeIosUrlOpener()
        val (launcher, recorder) = launcher(
            allowOriginOverride = false,
            coordinatorBuilder = {
                IosOAuthCoordinator({ it.create().apply { failStart() } }, Dispatchers.Unconfined, false)
            },
            opener = opener,
        )
        assertFalse(launcher.open(authUrl, 0xFFFFFFFF.toInt(), 0))
        assertEquals(1, recorder.sessions.size)
        assertEquals(authUrl, recorder.sessions.single().startedUrl)
        assertTrue(opener.opened.isEmpty())
    }

    @Test
    fun `regular https link opens system browser and returns its result`() = runTest {
        val opener = FakeIosUrlOpener().apply { result = true }
        val (launcher, recorder) = launcher(
            allowOriginOverride = false,
            coordinatorBuilder = { IosOAuthCoordinator({ it.create() }, Dispatchers.Unconfined, false) },
            opener = opener,
        )
        val url = "https://www.agimate.io/pricing"
        assertTrue(launcher.open(url, 0, 0))
        assertEquals(listOf(url), opener.opened)
        assertTrue(recorder.sessions.isEmpty())

        opener.result = false
        assertFalse(launcher.open(url, 0, 0))
        assertEquals(listOf(url, url), opener.opened)
        assertTrue(recorder.sessions.isEmpty())
    }

    @Test
    fun `dev http auth url opens auth session when origin override is enabled`() = runTest {
        val opener = FakeIosUrlOpener()
        val (launcher, recorder) = launcher(
            allowOriginOverride = true,
            coordinatorBuilder = { IosOAuthCoordinator({ it.create() }, Dispatchers.Unconfined, true) },
            opener = opener,
        )
        assertTrue(launcher.open(devAuthUrl, 0, 0))
        val session = recorder.sessions.single()
        assertEquals(devAuthUrl, session.startedUrl)
        assertEquals("agimate", session.callbackScheme)
        assertTrue(opener.opened.isEmpty())
    }

    @Test
    fun `evil host with agimate redirect opens browser not auth session`() = runTest {
        val opener = FakeIosUrlOpener()
        val (launcher, recorder) = launcher(
            allowOriginOverride = false,
            coordinatorBuilder = { IosOAuthCoordinator({ it.create() }, Dispatchers.Unconfined, false) },
            opener = opener,
        )
        val evil = "https://evil.example/user/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"
        assertTrue(launcher.open(evil, 0, 0))
        assertEquals(listOf(evil), opener.opened)
        assertTrue(recorder.sessions.isEmpty())
    }

    @Test
    fun `correct host wrong path opens browser not auth session`() = runTest {
        val opener = FakeIosUrlOpener()
        val (launcher, recorder) = launcher(
            allowOriginOverride = false,
            coordinatorBuilder = { IosOAuthCoordinator({ it.create() }, Dispatchers.Unconfined, false) },
            opener = opener,
        )
        val wrongPath =
            "https://api.agimate.io/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"
        assertTrue(launcher.open(wrongPath, 0, 0))
        assertEquals(listOf(wrongPath), opener.opened)
        assertTrue(recorder.sessions.isEmpty())
    }

    @Test
    fun `non auth https link with redirect to loopback opens browser not auth session`() = runTest {
        val opener = FakeIosUrlOpener()
        val (launcher, recorder) = launcher(
            allowOriginOverride = false,
            coordinatorBuilder = { IosOAuthCoordinator({ it.create() }, Dispatchers.Unconfined, false) },
            opener = opener,
        )
        val url =
            "https://api.agimate.io/user/oauth2/authorization/google?redirect_to=http%3A%2F%2F127.0.0.1%3A1234%2Fcallback"
        assertTrue(launcher.open(url, 0, 0))
        assertEquals(listOf(url), opener.opened)
        assertTrue(recorder.sessions.isEmpty())
    }
}
