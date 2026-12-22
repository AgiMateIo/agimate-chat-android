package ru.agimate.mobile.core.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Фейковая веб-сессия для тестов координатора и лаунчера: запоминает параметры запуска и умеет
 * доставлять исход вручную и отказывать в старте.
 */
internal class FakeIosAuthSession : IosAuthSession {
    var startedUrl: String? = null
    var callbackScheme: String? = null
    var onComplete: ((IosAuthSessionOutcome) -> Unit)? = null
    var cancelCount: Int = 0
        private set
    var startResult: Boolean = true
    var onCancel: (() -> Unit)? = null

    override fun start(
        url: String,
        callbackScheme: String,
        onComplete: (IosAuthSessionOutcome) -> Unit,
    ): Boolean {
        startedUrl = url
        this.callbackScheme = callbackScheme
        this.onComplete = onComplete
        return startResult
    }

    override fun cancel() {
        cancelCount++
        onCancel?.invoke()
    }

    fun emit(outcome: IosAuthSessionOutcome) {
        onComplete?.invoke(outcome)
    }

    fun failStart() {
        startResult = false
    }
}

class IosOAuthCoordinatorTest {

    @Test
    fun `openRound returns scheme redirect and rejects loopback`() = runTest {
        val coordinator = IosOAuthCoordinator({ FakeIosAuthSession() }, Dispatchers.Unconfined, false)
        assertEquals("agimate://auth", coordinator.openRound())
        assertFalse(coordinator.acceptsLoopbackRedirects)
    }

    @Test
    fun `auth session start passes agimate callback scheme and callback reaches flow`() = runTest {
        val session = FakeIosAuthSession()
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        val authUrl = "https://api.agimate.io/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"
        assertTrue(coordinator.startAuth(authUrl))
        assertEquals("agimate", session.callbackScheme)
        assertEquals(authUrl, session.startedUrl)
        val received = async { coordinator.callbacks.first() }
        session.emit(IosAuthSessionOutcome.Callback("agimate://auth?code=one"))
        val url = received.await()
        assertEquals("agimate://auth?code=one", url)
        assertIs<AuthRedirect.Code>(AuthRedirect.parse(url))
    }

    @Test
    fun `cancel and failure emit parseable error callbacks`() = runTest {
        val authUrl = "https://api.agimate.io/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"

        val cancelSession = FakeIosAuthSession()
        val cancelCoordinator = IosOAuthCoordinator({ cancelSession }, Dispatchers.Unconfined, false)
        assertTrue(cancelCoordinator.startAuth(authUrl))
        cancelSession.emit(IosAuthSessionOutcome.Cancelled)
        val cancelledUrl = withTimeoutOrNull(1000) { cancelCoordinator.callbacks.first() }
        assertIs<AuthRedirect.Failed>(AuthRedirect.parse(cancelledUrl))
        assertEquals("cancelled", (AuthRedirect.parse(cancelledUrl) as AuthRedirect.Failed).reason)

        val failureSession = FakeIosAuthSession()
        val failureCoordinator = IosOAuthCoordinator({ failureSession }, Dispatchers.Unconfined, false)
        assertTrue(failureCoordinator.startAuth(authUrl))
        failureSession.emit(IosAuthSessionOutcome.Failed("secret upstream details"))
        val failedUrl = withTimeoutOrNull(1000) { failureCoordinator.callbacks.first() }
        assertIs<AuthRedirect.Failed>(AuthRedirect.parse(failedUrl))
        assertEquals("unavailable", (AuthRedirect.parse(failedUrl) as AuthRedirect.Failed).reason)
        assertFalse(failedUrl!!.contains("secret upstream details"))
    }

    @Test
    fun `closeRound cancels session and drops late completion`() = runTest {
        val session = FakeIosAuthSession()
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertTrue(coordinator.startAuth(AUTH_URL))
        coordinator.closeRound()
        assertEquals(1, session.cancelCount)
        coordinator.closeRound()
        assertEquals(1, session.cancelCount)

        session.emit(IosAuthSessionOutcome.Callback("agimate://auth?code=late"))
        assertNull(withTimeoutOrNull(100) { coordinator.callbacks.first() })
    }

    @Test
    fun `closeRound with synchronous completion from cancel does not deadlock and ignores stale outcome`() = runTest {
        val session = FakeIosAuthSession()
        session.onCancel = {
            session.emit(IosAuthSessionOutcome.Callback("agimate://auth?code=stale"))
        }
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertTrue(coordinator.startAuth(AUTH_URL))
        coordinator.closeRound()
        assertEquals(1, session.cancelCount)
        assertNull(withTimeoutOrNull(100) { coordinator.callbacks.first() })
    }

    @Test
    fun `openRound drains callback queued from previous round`() = runTest {
        val session = FakeIosAuthSession()
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertTrue(coordinator.startAuth(AUTH_URL))
        session.emit(IosAuthSessionOutcome.Callback("agimate://auth?code=old"))
        assertEquals("agimate://auth", coordinator.openRound())
        assertNull(withTimeoutOrNull(100) { coordinator.callbacks.first() })

        assertTrue(coordinator.startAuth(AUTH_URL))
        val received = async { coordinator.callbacks.first() }
        session.emit(IosAuthSessionOutcome.Callback("agimate://auth?code=new"))
        assertEquals("agimate://auth?code=new", received.await())
    }

    @Test
    fun `new session start cancels previous and late cancel of old session does not abort new`() = runTest {
        val first = FakeIosAuthSession()
        val second = FakeIosAuthSession()
        val sessions = ArrayDeque(listOf(first, second))
        val coordinator = IosOAuthCoordinator({ sessions.removeFirst() }, Dispatchers.Unconfined, false)
        assertTrue(coordinator.startAuth(AUTH_URL))
        assertTrue(coordinator.startAuth(AUTH_URL))
        assertEquals(1, first.cancelCount)

        // запоздалый Cancelled старой сессии приходит после старта новой
        first.emit(IosAuthSessionOutcome.Cancelled)
        assertNull(withTimeoutOrNull(100) { coordinator.callbacks.first() })

        val received = async { coordinator.callbacks.first() }
        second.emit(IosAuthSessionOutcome.Callback("agimate://auth?code=new"))
        assertEquals("agimate://auth?code=new", received.await())
    }

    @Test
    fun `callback with wrong scheme or host becomes error callback`() = runTest {
        val session = FakeIosAuthSession()
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)

        assertTrue(coordinator.startAuth(AUTH_URL))
        session.emit(IosAuthSessionOutcome.Callback("agimate://evil?code=x"))
        val wrongHost = withTimeoutOrNull(1000) { coordinator.callbacks.first() }
        assertIs<AuthRedirect.Failed>(AuthRedirect.parse(wrongHost))

        assertTrue(coordinator.startAuth(AUTH_URL))
        session.emit(IosAuthSessionOutcome.Callback("https://agimate.io/auth?code=x"))
        val wrongScheme = withTimeoutOrNull(1000) { coordinator.callbacks.first() }
        assertIs<AuthRedirect.Failed>(AuthRedirect.parse(wrongScheme))
    }

    @Test
    fun `non auth links are not started as web auth session`() = runTest {
        val session = FakeIosAuthSession()
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertFalse(coordinator.startAuth("https://www.agimate.io/pricing"))
        assertFalse(
            coordinator.startAuth(
                "https://api.agimate.io/oauth2/authorization/google?redirect_to=http%3A%2F%2F127.0.0.1%3A1234%2Fcallback"
            )
        )
        assertNull(session.startedUrl)
    }

    @Test
    fun `dev http auth url starts session only when allowInsecure`() = runTest {
        val session = FakeIosAuthSession()
        val dev = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, allowInsecure = true)
        val url = "http://localhost:8000/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"
        assertTrue(dev.startAuth(url))
        assertEquals(url, session.startedUrl)

        val prod = IosOAuthCoordinator({ FakeIosAuthSession() }, Dispatchers.Unconfined, allowInsecure = false)
        assertFalse(prod.startAuth(url))
    }

    @Test
    fun `start failure returns false and emits no callback`() = runTest {
        val session = FakeIosAuthSession().apply { failStart() }
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertFalse(coordinator.startAuth(AUTH_URL))
        assertNull(withTimeoutOrNull(100) { coordinator.callbacks.first() })
        assertEquals(AUTH_URL, session.startedUrl)
    }

    @Test
    fun `synchronous completion inside start is delivered`() = runTest {
        val session = object : IosAuthSession {
            override fun start(
                url: String,
                callbackScheme: String,
                onComplete: (IosAuthSessionOutcome) -> Unit,
            ): Boolean {
                onComplete(IosAuthSessionOutcome.Callback("agimate://auth?code=sync"))
                return true
            }

            override fun cancel() = Unit
        }
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertTrue(coordinator.startAuth(AUTH_URL))
        val url = withTimeoutOrNull(1000) { coordinator.callbacks.first() }
        assertEquals("agimate://auth?code=sync", url)
    }

    @Test
    fun `ios oauth url classifier requires exact agimate redirect`() {
        assertTrue(isIosOAuthUrl(AUTH_URL))
        assertTrue(
            isIosOAuthUrl(
                "http://localhost:8000/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = true,
            )
        )
        assertFalse(
            isIosOAuthUrl("http://localhost:8000/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth")
        )
        assertFalse(isIosOAuthUrl("https://www.agimate.io/pricing"))
        assertFalse(
            isIosOAuthUrl(
                "https://api.agimate.io/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth%2Fextra"
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "https://api.agimate.io/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fevil"
            )
        )
        assertFalse(isIosOAuthUrl("ftp://api.agimate.io/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"))
        assertFalse(isIosOAuthUrl("not a url"))
    }

    private companion object {
        const val AUTH_URL = "https://api.agimate.io/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"
    }
}
