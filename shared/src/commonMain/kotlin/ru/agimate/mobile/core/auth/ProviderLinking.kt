package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.di.ApplicationScope
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.apiCall
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.network.unwrap
import ru.agimate.mobile.core.platform.SettingsStore
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText

/** Чем кончилась привязка. Четыре исхода приходят с кодом 200, включая два отказа по существу. */
enum class LinkOutcome {
    /** Привязали. */
    LINKED,

    /** Этот же аккаунт провайдера уже был привязан — не ошибка, тот же экран успеха. */
    ALREADY_YOURS,

    /** Аккаунт провайдера принадлежит кому-то ещё; аккаунты не сливаются никогда. */
    TAKEN,

    /** У человека уже есть другой аккаунт этого провайдера: один провайдер — одна дверь. */
    PROVIDER_OCCUPIED,

    /** Сервер назвал исход, которого приложение не знает: показываем как отказ, а не как успех. */
    UNKNOWN;

    val success: Boolean get() = this == LINKED || this == ALREADY_YOURS

    companion object {
        fun of(raw: String?): LinkOutcome =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNKNOWN
    }
}

sealed interface LinkState {
    data object Idle : LinkState

    /** Доказательство приехало, меняем его на связь с аккаунтом. */
    data class Working(val provider: AuthProvider?) : LinkState

    data class Done(val provider: AuthProvider?, val outcome: LinkOutcome) : LinkState

    data class Failed(val text: UiText) : LinkState
}

/**
 * Привязка провайдера к уже открытому аккаунту — четвёртый путь, единственный, который не выдаёт
 * токенов.
 *
 * Живёт синглтоном, а не во ViewModel экрана, по устройству возврата: доказательство приезжает в
 * тот же deep link, что и вход, то есть в Activity, — а экран способов входа к этому моменту может
 * быть и пересоздан, и закрыт. Обмен начинается сразу по возвращении и не ждёт, пока человек
 * что-нибудь нажмёт: пять минут жизни доказательства отведены на дорогу от колбэка до запроса, а не
 * на раздумья.
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
class ProviderLinking @Inject constructor(
    private val settings: SettingsStore,
    private val repository: AuthRepository,
    private val api: AuthMethodsApi,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val clock: TokenRefresher.Clock,
) {
    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    val state: StateFlow<LinkState> = _state.asStateFlow()

    /**
     * Провайдер, за которым ушли в браузер. Он же признак «идёт привязка, а не вход»: возврат с
     * `?error=` в обоих путях выглядит одинаково, и различить их больше нечем.
     *
     * Живёт в памяти и гаснет на первом же возврате в приложение ([abandon]) — это состояние
     * экрана, а не разрешение принять доказательство. Разрешение — в метках: их «круг привязки
     * начали мы» лежит в [SettingsStore] под файлом [MARKS]. Метка переживает смерть процесса
     * намеренно: браузер поднимается рядом, и убить нас в этот момент система может запросто — а
     * вернувшееся доказательство тогда окажется честным, но непринятым. Секрета в метке нет: имя
     * провайдера и время. Обычное хранилище, без Keystore.
     */
    private val pending = AtomicReference<AuthProvider?>(null)

    /**
     * Доказательство, которое уже погасили. Тот же intent приезжает в Activity второй раз при её
     * пересоздании — от поворота экрана, например, — и без этой памяти второй заход получил бы 403
     * на потраченном доказательстве и показал отказ поверх удавшейся привязки.
     */
    private val spent = AtomicReference<String?>(null)

    val awaiting: Boolean get() = pending.load() != null

    /**
     * Адрес круга привязки. Открывать — в системном браузере, как и вход.
     *
     * Круг тоже открывает платформенный redirect (на desktop — loopback-listener): адрес берётся
     * до разметки круга, поэтому сбой listener'а не оставляет ни меток, ни ожидания.
     */
    suspend fun begin(provider: AuthProvider): String {
        val url = repository.linkingUri(provider)
        pending.store(provider)
        settings.putString(MARKS, KEY_PROVIDER, provider.code)
        settings.putLong(MARKS, KEY_STARTED_AT, clock.nowMillis())
        _state.value = LinkState.Idle
        return url
    }

    /**
     * Круг не дошёл до конца: провайдер отказал, или человек закрыл вкладку.
     *
     * Метку не трогаем. Зовётся это на каждом возврате в приложение, а вернуться человек может и
     * посреди круга — переключился на другое приложение и обратно. Стерев метку здесь, мы отвергли
     * бы доказательство, которого сами же и просили минуту назад.
     */
    fun abandon() {
        pending.store(null)
        repository.closeRedirectRound()
    }

    fun failed(text: UiText = uiText(Res.string.link_failed_retry)) {
        pending.store(null)
        repository.closeRedirectRound()
        _state.value = LinkState.Failed(text)
    }

    /**
     * Второй шаг: доказательство меняется на связь с **этим** аккаунтом — тем, чей токен уйдёт в
     * заголовке. Провайдер из редиректа нужен только для текста на экране; что именно привязано,
     * говорит ответ.
     *
     * Доказательство, которого не просили, выбрасывается: круг должно было начать это приложение.
     * Сервер связывает провайдера с аккаунтом по заголовку `Authorization` и держится на том, что
     * заголовок пошлёт только своя страница, — но здесь его посылаем мы, сами, за любой пришедший
     * `link_proof`. Без этой проверки хватает подсунуть телефону ссылку с чужим доказательством
     * (ссылкой в переписке, редиректом со страницы, интентом от другого приложения — Activity
     * экспортирована), чтобы аккаунт провайдера злоумышленника стал дверью в аккаунт жертвы. И
     * молча: [state] читает только экран способов входа, а его в этот момент может не быть.
     *
     * Молчим и мы: показать по такой ссылке нечего, любое сообщение стало бы текстом, который
     * выбрал чужой человек, и временем, которое выбрал он же.
     *
     * Метка живёт ровно столько, сколько само доказательство. Просроченная не хуже отсутствующей:
     * сервер такое доказательство всё равно не примет, а окно, в которое подсунутое чужое сойдёт
     * за наше, сужается до пяти минут после того, как человек сам нажал «привязать».
     */
    fun redeem(proof: String, provider: AuthProvider?) {
        val started = settings.getLong(MARKS, KEY_STARTED_AT, 0L)
        if (started == 0L || clock.nowMillis() - started > PROOF_LIFETIME_MS) return
        if (spent.exchange(proof) == proof) return

        val known = provider
            ?: AuthProvider.of(settings.getString(MARKS, KEY_PROVIDER))
            ?: pending.load()
        settings.clear(MARKS)
        pending.store(null)
        _state.value = LinkState.Working(known)

        scope.launch {
            try {
                val result = apiCall { api.link(LinkProofRequest(proof)) }
                    .unwrap("привязка провайдера")
                _state.value = LinkState.Done(
                    provider = AuthProvider.of(result.provider) ?: known,
                    outcome = LinkOutcome.of(result.outcome),
                )
            } catch (e: Throwable) {
                _state.value = LinkState.Failed(
                    when (val failure = e.toApiException()) {
                        // Просрочено, потрачено или подделано — круг придётся пройти заново.
                        is ApiException.Forbidden -> uiText(Res.string.link_proof_expired)
                        else -> failure.text
                    }
                )
            }
        }
    }

    /** Экран показал исход — дальше состояние жить не должно. */
    fun consume() {
        _state.value = LinkState.Idle
    }

    private companion object {
        const val MARKS = "provider_linking"
        const val KEY_PROVIDER = "provider"
        const val KEY_STARTED_AT = "started_at"

        /** Столько живёт доказательство на сервере. Дольше метки держать незачем. */
        const val PROOF_LIFETIME_MS = 5 * 60 * 1000L
    }
}
