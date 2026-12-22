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
        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
        assertEquals("agimate", session.callbackScheme)
        assertEquals(AUTH_URL, session.startedUrl)
        val received = async { coordinator.callbacks.first() }
        session.emit(IosAuthSessionOutcome.Callback("agimate://auth?code=one"))
        val url = received.await()
        assertEquals("agimate://auth?code=one", url)
        assertIs<AuthRedirect.Code>(AuthRedirect.parse(url))
    }

    @Test
    fun `cancel and failure emit parseable error callbacks`() = runTest {
        val cancelSession = FakeIosAuthSession()
        val cancelCoordinator = IosOAuthCoordinator({ cancelSession }, Dispatchers.Unconfined, false)
        assertTrue(cancelCoordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
        cancelSession.emit(IosAuthSessionOutcome.Cancelled)
        val cancelledUrl = withTimeoutOrNull(1000) { cancelCoordinator.callbacks.first() }
        assertIs<AuthRedirect.Failed>(AuthRedirect.parse(cancelledUrl))
        assertEquals("cancelled", (AuthRedirect.parse(cancelledUrl) as AuthRedirect.Failed).reason)

        val failureSession = FakeIosAuthSession()
        val failureCoordinator = IosOAuthCoordinator({ failureSession }, Dispatchers.Unconfined, false)
        assertTrue(failureCoordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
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
        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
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
        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
        coordinator.closeRound()
        assertEquals(1, session.cancelCount)
        assertNull(withTimeoutOrNull(100) { coordinator.callbacks.first() })
    }

    @Test
    fun `openRound drains callback queued from previous round`() = runTest {
        val session = FakeIosAuthSession()
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
        session.emit(IosAuthSessionOutcome.Callback("agimate://auth?code=old"))
        assertEquals("agimate://auth", coordinator.openRound())
        assertNull(withTimeoutOrNull(100) { coordinator.callbacks.first() })

        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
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
        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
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

        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
        session.emit(IosAuthSessionOutcome.Callback("agimate://evil?code=x"))
        val wrongHost = withTimeoutOrNull(1000) { coordinator.callbacks.first() }
        assertIs<AuthRedirect.Failed>(AuthRedirect.parse(wrongHost))

        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
        session.emit(IosAuthSessionOutcome.Callback("https://agimate.io/auth?code=x"))
        val wrongScheme = withTimeoutOrNull(1000) { coordinator.callbacks.first() }
        assertIs<AuthRedirect.Failed>(AuthRedirect.parse(wrongScheme))
    }

    @Test
    fun `non auth links are not started as web auth session`() = runTest {
        val session = FakeIosAuthSession()
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertFalse(coordinator.startAuth("https://www.agimate.io/pricing", EXPECTED_USER_BASE))
        assertFalse(
            coordinator.startAuth(
                "$EXPECTED_USER_BASE/oauth2/authorization/google?redirect_to=http%3A%2F%2F127.0.0.1%3A1234%2Fcallback",
                EXPECTED_USER_BASE,
            )
        )
        assertNull(session.startedUrl)
    }

    @Test
    fun `dev http auth url starts session only when allowInsecure and expected base matches`() = runTest {
        val session = FakeIosAuthSession()
        val dev = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, allowInsecure = true)
        assertTrue(dev.startAuth(DEV_AUTH_URL, DEV_USER_BASE))
        assertEquals(DEV_AUTH_URL, session.startedUrl)

        val prod = IosOAuthCoordinator({ FakeIosAuthSession() }, Dispatchers.Unconfined, allowInsecure = false)
        assertFalse(prod.startAuth(DEV_AUTH_URL, DEV_USER_BASE))

        val prodWithInsecure = IosOAuthCoordinator({ FakeIosAuthSession() }, Dispatchers.Unconfined, allowInsecure = true)
        assertFalse(prodWithInsecure.startAuth(DEV_AUTH_URL, EXPECTED_USER_BASE))
    }

    @Test
    fun `start failure returns false and emits no callback`() = runTest {
        val session = FakeIosAuthSession().apply { failStart() }
        val coordinator = IosOAuthCoordinator({ session }, Dispatchers.Unconfined, false)
        assertFalse(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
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
        assertTrue(coordinator.startAuth(AUTH_URL, EXPECTED_USER_BASE))
        val url = withTimeoutOrNull(1000) { coordinator.callbacks.first() }
        assertEquals("agimate://auth?code=sync", url)
    }

    @Test
    fun `ios oauth url classifier requires configured origin path and single redirect`() {
        assertTrue(isIosOAuthUrl(AUTH_URL, allowInsecure = false, expectedUserBase = EXPECTED_USER_BASE))
        assertTrue(
            isIosOAuthUrl(
                "https://api.agimate.io:443/user/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )
        assertTrue(
            isIosOAuthUrl(
                "https://API.agimate.io/user/oauth2/authorization/yandex?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )

        // dev http: только при allowInsecure=true и ожидаемом http-origin
        assertTrue(isIosOAuthUrl(DEV_AUTH_URL, allowInsecure = true, expectedUserBase = DEV_USER_BASE))
        assertFalse(isIosOAuthUrl(DEV_AUTH_URL, allowInsecure = false, expectedUserBase = DEV_USER_BASE))
        assertFalse(isIosOAuthUrl(DEV_AUTH_URL, allowInsecure = true, expectedUserBase = EXPECTED_USER_BASE))
        assertFalse(isIosOAuthUrl(DEV_AUTH_URL, allowInsecure = false, expectedUserBase = EXPECTED_USER_BASE))

        // чужой origin с валидным redirect_to
        assertFalse(
            isIosOAuthUrl(
                "https://evil.example/user/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "https://api.agimate.io.evil.example/user/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )

        // неверный путь провайдерского старта
        assertFalse(
            isIosOAuthUrl(
                "https://api.agimate.io/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/evil?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/oauth2/authorization/google/extra?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/oauth2/authorization/google/../x?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/oauth2/authorization/?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/oauth2/authorization/go%6fgle?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )

        // дубли redirect_to
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth&redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth&redirect_to=agimate%3A%2F%2Fevil",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )

        // неверный порт
        assertFalse(
            isIosOAuthUrl(
                "https://api.agimate.io:8443/user/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth",
                allowInsecure = false,
                expectedUserBase = EXPECTED_USER_BASE,
            )
        )

        // прочие отказы
        assertFalse(isIosOAuthUrl("https://www.agimate.io/pricing", false, EXPECTED_USER_BASE))
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth%2Fextra",
                false,
                EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "$EXPECTED_USER_BASE/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fevil",
                false,
                EXPECTED_USER_BASE,
            )
        )
        assertFalse(
            isIosOAuthUrl(
                "ftp://api.agimate.io/user/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth",
                false,
                EXPECTED_USER_BASE,
            )
        )
        assertFalse(isIosOAuthUrl("not a url", false, EXPECTED_USER_BASE))
    }

    private companion object {
        const val EXPECTED_USER_BASE = "https://api.agimate.io/user"
        const val DEV_USER_BASE = "http://localhost:8000/user"
        const val AUTH_URL = "$EXPECTED_USER_BASE/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"
        const val DEV_AUTH_URL = "$DEV_USER_BASE/oauth2/authorization/google?redirect_to=agimate%3A%2F%2Fauth"
    }
}
