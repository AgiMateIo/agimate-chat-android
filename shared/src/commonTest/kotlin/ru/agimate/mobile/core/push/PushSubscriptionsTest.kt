package ru.agimate.mobile.core.push

import io.ktor.http.HttpMethod
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import ru.agimate.mobile.core.auth.AuthTokens
import ru.agimate.mobile.core.auth.CurrentSession
import ru.agimate.mobile.core.auth.TokenRefresher
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.data.push.PushApi
import ru.agimate.mobile.data.push.PushSubscriptionRequest
import ru.agimate.mobile.data.push.PushUnsubscribeRequest
import ru.agimate.mobile.testing.FakeTokenStore
import ru.agimate.mobile.testing.RecordingLogger

private const val PROVIDER = "rustore"

/**
 * Ради этого класс и появился: у SDK запрос токенов сам поднимает колбэк «новый токен», и пока
 * отправителей было двое — ветка входа и ветка колбэка, — один и тот же токен уезжал на сервер
 * дважды. Поэтому фейковый транспорт здесь ведёт себя так же.
 *
 * Сведение живёт в `backgroundScope`, а его с coroutines 1.10 не трогает `advanceUntilIdle()` —
 * отсюда `runCurrent()`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PushSubscriptionsTest {

    /** Управляемые часы: карантин и подтверждения проверяются без зависимости от системного времени. */
    private var now = 1_000_000L

    @Test
    fun `вход и колбэк транспорта дают одну регистрацию`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val transport = FakeTransport(token = "T1")
        val subscriptions = subscriptions(transport, api.api, store)

        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        assertEquals(listOf("T1"), api.subscribed.map { it.token })
        assertEquals(listOf(PROVIDER), api.subscribed.map { it.provider })
    }

    @Test
    fun `тот же токен ещё раз — сервер не трогаем`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val subscriptions = subscriptions(FakeTransport(token = "T1"), api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        subscriptions.onTransportToken(PROVIDER, "T1")
        runCurrent()

        assertEquals(1, api.subscribed.size)
    }

    @Test
    fun `перевход регистрирует заново — подписка принадлежит входу`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val transport = FakeTransport(token = "T1", afterDrop = "T2")
        subscriptions(transport, api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        // Вход кончился не по нашей воле: токены вычищены, транспорт отозван, SDK выдал новый.
        store.clear()
        runCurrent()
        store.save(AuthTokens("access", "refresh", "s2"))
        runCurrent()

        assertEquals(listOf("T1", "T2"), api.subscribed.map { it.token })
        assertEquals(listOf(mapOf(PROVIDER to "T1")), transport.dropped)
    }

    @Test
    fun `выход не регистрирует токен, выданный взамен отозванного`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val subscriptions = subscriptions(FakeTransport(token = "T1", afterDrop = "T2"), api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        // Снятие подписки идёт до очистки токенов, то есть вход в этот момент ещё жив.
        subscriptions.signOut()
        runCurrent()
        store.clear()
        runCurrent()

        assertEquals(listOf("T1"), api.unsubscribed.map { it.token })
        assertEquals(listOf("T1"), api.subscribed.map { it.token })
    }

    /**
     * Инцидент 20.08.2026: после перевхода приложение зарегистрировало оба токена, отозванных
     * минутой раньше, и первое же уведомление их снесло. Отзыв у SDK не мгновенный — `getTokens()`
     * в этом окне продолжает отдавать старое, и верить ему нельзя.
     */
    @Test
    fun `отозванный токен не регистрируется, даже если транспорт его отдаёт`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        // SDK держится за отозванное значение: отдаёт его и колбэком, и на запрос.
        val subscriptions = subscriptions(FakeTransport(token = "T1", afterDrop = "T1"), api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        subscriptions.signOut()
        runCurrent()
        store.clear()
        runCurrent()
        store.save(AuthTokens("access", "refresh", "s2"))
        runCurrent()

        // Только регистрация до выхода: новый вход ждёт, пока SDK выдаст другое значение.
        assertEquals(listOf("T1"), api.subscribed.map { it.token })
    }

    /** Обратная сторона карантина: другое значение — это свежая выдача, и она уходит сразу. */
    @Test
    fun `после выхода свежий токен регистрируется без задержки`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val subscriptions = subscriptions(FakeTransport(token = "T1", afterDrop = "T2"), api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        subscriptions.signOut()
        runCurrent()
        store.clear()
        runCurrent()
        store.save(AuthTokens("access", "refresh", "s2"))
        runCurrent()

        assertEquals(listOf("T1", "T2"), api.subscribed.map { it.token })
    }

    /**
     * У RuStore токен пропадает целиком, пока SDK переподписывается через `ru.vk.store`. Пока
     * снимок сливался со старым состоянием, канал числился живым и продолжал уезжать на сервер.
     */
    @Test
    fun `канал, пропавший из снимка транспорта, больше не отправляется`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val transport = FakeTransport(token = "T1", others = mapOf("firebase" to "F1"))
        val subscriptions = subscriptions(transport, api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()
        assertEquals(1, api.subscribed.count { it.token == "F1" })

        transport.loses("firebase")
        // Починка с экрана устройств: сервер опроверг подтверждение, шлём всё желаемое заново.
        subscriptions.repair(observedAt = now + 1_000)

        assertEquals(2, api.subscribed.count { it.token == "T1" })
        assertEquals(1, api.subscribed.count { it.token == "F1" })
    }

    /**
     * Стенд, 20.08.2026: после входа транспорт ещё не поднялся, и приложение осталось ждать повода.
     * Поводом оказался заход в профиль — две с половиной минуты без уведомлений. Своего события
     * «токен готов» у SDK нет, поэтому спрашиваем сами, с отступом.
     */
    @Test
    fun `после входа транспорт переспрашивают, пока он не выдаст токен`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val transport = FakeTransport(token = null)
        subscriptions(transport, api.api, store)

        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()
        assertEquals(emptyList<String>(), api.subscribed.map { it.token })

        transport.issues("T1")
        testScheduler.advanceTimeBy(3_000)
        runCurrent()

        assertEquals(listOf("T1"), api.subscribed.map { it.token })
    }

    @Test
    fun `починка отправляет заново, если сервер видел старое состояние`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val subscriptions = subscriptions(FakeTransport(token = "T1"), api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        // Список устройств прочитан позже нашего подтверждения — значит сервер его уже опроверг.
        assertTrue(subscriptions.repair(observedAt = now + 1_000))

        assertEquals(listOf("T1", "T1"), api.subscribed.map { it.token })
    }

    @Test
    fun `починка не задваивает то, что сверка отправила после наблюдения`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val observedAt = now - 1_000
        val subscriptions = subscriptions(FakeTransport(token = "T1"), api.api, store)

        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        assertFalse(subscriptions.repair(observedAt = observedAt))

        assertEquals(listOf("T1"), api.subscribed.map { it.token })
    }

    @Test
    fun `выход снимает подписку и отзывает токен`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val transport = FakeTransport(token = "T1")
        val subscriptions = subscriptions(transport, api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        subscriptions.signOut()

        assertEquals(listOf("T1"), api.unsubscribed.map { it.token })
        assertEquals(listOf(mapOf(PROVIDER to "T1")), transport.dropped)
    }

    /**
     * Тот же карантин, но выход непроизвольный: сессию отозвали с другого устройства, и токены
     * просто кончились — `signOut()` при этом никто не звал. Раньше карантин ставила только кнопка
     * «Выход», и этот путь регистрировал отозванные значения как живые: уведомлений не было до
     * перезапуска приложения, а памятка выглядела свежей, так что суточная переотправка не спасала.
     */
    @Test
    fun `отозванная сессия ставит тот же карантин, что и выход по кнопке`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val subscriptions = subscriptions(FakeTransport(token = "T1", afterDrop = "T1"), api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        // Токены кончились сами — ни выхода по кнопке, ни снятия подписки.
        store.clear()
        runCurrent()
        store.save(AuthTokens("access", "refresh", "s2"))
        runCurrent()

        assertEquals(listOf("T1"), api.subscribed.map { it.token })
    }

    /** Обратная сторона: карантин держит отозванное, а не всё подряд — свежее уходит сразу. */
    @Test
    fun `после отозванной сессии свежий токен регистрируется`() = runTest {
        val store = FakeTokenStore(null)
        val api = RecordingPushApi()
        val subscriptions = subscriptions(FakeTransport(token = "T1", afterDrop = "T2"), api.api, store)
        store.save(AuthTokens("access", "refresh", "s1"))
        runCurrent()

        store.clear()
        runCurrent()
        store.save(AuthTokens("access", "refresh", "s2"))
        runCurrent()

        assertEquals(listOf("T1", "T2"), api.subscribed.map { it.token })
    }

    /** Собранный так же, как в приложении: колбэк транспорта уходит владельцу подписки. */
    private fun kotlinx.coroutines.test.TestScope.subscriptions(
        transport: FakeTransport,
        api: PushApi,
        store: FakeTokenStore,
    ): PushSubscriptions {
        val subscriptions = PushSubscriptions(
            transport = transport,
            api = api,
            registrations = InMemoryRegistrationLog(),
            session = CurrentSession(store, backgroundScope),
            scope = backgroundScope,
            config = AppConfig(
                debug = false,
                apiOrigin = "https://example.invalid",
                siteOrigin = "https://example.invalid",
                allowOriginOverride = false,
                useAppLink = false,
                rustoreProjectId = "",
                appVersionName = "test",
            ),
            logger = RecordingLogger(),
            clock = TokenRefresher.Clock { now },
        )
        transport.onToken = subscriptions::onTransportToken
        subscriptions.start()
        return subscriptions
    }
}

/** Транспорт, который ведёт себя как SDK: запрос токенов сам поднимает колбэк «новый токен». */
private class FakeTransport(
    private var token: String?,
    private val afterDrop: String? = null,
    private var others: Map<String, String> = emptyMap(),
) : PushTransport {

    var onToken: ((String, String) -> Unit)? = null
    val dropped = mutableListOf<Map<String, String>>()

    override val configured: Boolean = true

    override fun start(
        onMessage: (PushMessage) -> Unit,
        onToken: (provider: String, token: String) -> Unit,
    ) {
        this.onToken = onToken
    }

    override suspend fun tokens(): Map<String, String> {
        val current = token ?: return others
        onToken?.invoke(PROVIDER, current)
        return others + (PROVIDER to current)
    }

    /** Канал пропал у SDK: так ведёт себя RuStore, когда переподписывается через `ru.vk.store`. */
    fun loses(provider: String) {
        others = others - provider
    }

    /** Транспорт поднялся и выдал токен — но сам об этом не объявил, как и настоящий SDK. */
    fun issues(fresh: String) {
        token = fresh
    }

    override suspend fun dropTokens(tokens: Map<String, String>) {
        if (tokens.isEmpty()) return
        dropped += tokens
        token = afterDrop
        // Как настоящий SDK: отозвали токен — он тут же выдаёт новый и объявляет его колбэком.
        afterDrop?.let { onToken?.invoke(PROVIDER, it) }
    }
}

/** Настоящий [PushApi] на MockEngine с записью разобранных тел запросов. */
private class RecordingPushApi {

    val subscribed = mutableListOf<PushSubscriptionRequest>()
    val unsubscribed = mutableListOf<PushUnsubscribeRequest>()

    val api: PushApi = PushApi(
        mockClient({ request ->
            when (request.method) {
                HttpMethod.Put -> subscribed += ApiJson.decodeFromString(
                    PushSubscriptionRequest.serializer(),
                    request.bodyText(),
                )
                HttpMethod.Delete -> unsubscribed += ApiJson.decodeFromString(
                    PushUnsubscribeRequest.serializer(),
                    request.bodyText(),
                )
            }
            jsonResponse("""{"response":"ok"}""")
        }),
    )
}

private class InMemoryRegistrationLog : PushRegistrationLog {

    private var confirmation: PushConfirmation? = null
    private var revocation: PushRevocation? = null

    override fun read(): PushConfirmation? = confirmation

    override fun write(confirmation: PushConfirmation) {
        this.confirmation = confirmation
    }

    /** Как в реализации на префах: выход стирает подтверждение, но не карантин. */
    override fun forget() {
        confirmation = null
    }

    override fun readRevocation(): PushRevocation? = revocation

    override fun writeRevocation(revocation: PushRevocation?) {
        this.revocation = revocation
    }
}
