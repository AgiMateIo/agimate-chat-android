package ru.agimate.mobile.data.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.agimate.mobile.core.auth.AuthRepository
import ru.agimate.mobile.core.auth.CurrentSession
import ru.agimate.mobile.core.auth.TokenRefresher
import ru.agimate.mobile.core.auth.TokenStore
import ru.agimate.mobile.core.di.ApplicationScope
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.apiCall
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.network.unwrap
import ru.agimate.mobile.core.platform.FileCache
import ru.agimate.mobile.core.push.NotificationPresenter
import ru.agimate.mobile.core.push.PushSubscriptions
import ru.agimate.mobile.core.realtime.RealtimeClient
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.data.drafts.DraftStore
import ru.agimate.mobile.data.user.UserApi
import ru.agimate.mobile.data.user.UserProfile

/** С чем приложение имеет дело прямо сейчас. */
sealed interface AppSession {
    /** Ещё не знаем — читаем хранилище и профиль. */
    data object Loading : AppSession

    data object SignedOut : AppSession

    /** Роль `GUEST`: вход прошёл, токены выданы, а в продукт аккаунт ещё не пустили. */
    data class AwaitingApproval(val profile: UserProfile) : AppSession

    data class Active(val profile: UserProfile) : AppSession

    /** Токены есть, но профиль не удалось получить — обычно нет связи. */
    data class Unavailable(val text: UiText) : AppSession
}

/**
 * Кто вошёл и что ему можно. Профиль перечитывается при старте и после каждого возвращения в
 * приложение: одобрение администратором может прийти в любой момент, и человек не должен
 * перезапускать приложение, чтобы его увидеть.
 */
@SingleIn(AppScope::class)
class SessionManager @Inject constructor(
    private val tokenStore: TokenStore,
    private val refresher: TokenRefresher,
    private val userApi: UserApi,
    private val authRepository: AuthRepository,
    private val realtime: RealtimeClient,
    private val currentSession: CurrentSession,
    private val push: PushSubscriptions,
    private val notifications: NotificationPresenter,
    private val drafts: DraftStore,
    private val files: FileCache,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<AppSession>(AppSession.Loading)
    val state: StateFlow<AppSession> = _state.asStateFlow()

    private val loading = Mutex()

    /** Идентификатор строки этого устройства в списке сессий. */
    val currentSessionId: String? get() = currentSession.current

    init {
        scope.launch {
            tokenStore.tokens.collect { tokens ->
                if (tokens == null) {
                    // Токенов нет — живому соединению не на чем держаться, и его токены тоже мертвы.
                    realtime.stop()
                    // Черновик — текст человека, и уходит он вместе с токенами. Место общее для
                    // выхода по кнопке и выхода по мёртвому refresh: после второго в приложение
                    // может войти другой человек, и чужие незаконченные сообщения он видеть не должен.
                    drafts.clear()
                    // По той же причине гаснет и шторка: висящее уведомление показывает ответ агента
                    // целиком, и после выхода оно читается кем угодно, не открывая приложения.
                    notifications.cancelAll()
                    // И по той же — кэш скачанных вложений. Свой срок у него про другое: сколько
                    // файл нужен чужому приложению, до суток. Смена человека этот срок не ждёт.
                    files.clear()
                    _state.value = AppSession.SignedOut
                } else {
                    loadProfile()
                }
            }
        }
    }

    /**
     * Позвать при возвращении в приложение.
     *
     * Обновление здесь — вторая половина политики токенов, к обработке 401 в придачу. Часовой
     * access успевает протухнуть, пока телефон спит, и без этого первый же запрос после
     * пробуждения платил бы лишним кругом «401 — обновление — повтор». [TokenRefresher.refreshIfDue]
     * сам решает, пора ли: до девяти десятых срока он не делает ничего.
     */
    fun refresh() {
        scope.launch {
            refresher.refreshIfDue()
            loadProfile()
        }
    }

    /**
     * Выход. Подписку на пуши снимаем здесь, до очистки токенов: порядок принадлежит сессии, а не
     * экрану, который нажали. После очистки запрос ушёл бы без авторизации, и устройство осталось
     * бы в списке — с уведомлениями о переписках, которых человек больше не видит.
     */
    suspend fun signOut() {
        push.signOut()
        authRepository.logout()
    }

    /**
     * Смена адреса сервера.
     *
     * Старая сессия закрывается целиком, пока адрес ещё прежний: снять подписку на пуши и
     * отозвать строку входа можно только на сервере, который их выдал. Затем токены очищаются,
     * применяется новый адрес и читается уже пустая сессия — на другом сервере человек не вошёл.
     * Новая сессия начинается только со входа.
     */
    suspend fun switchOrigin(apply: () -> Unit) {
        signOut()
        apply()
        refresh()
    }

    private suspend fun loadProfile() = loading.withLock {
        if (tokenStore.load() == null) {
            _state.value = AppSession.SignedOut
            return@withLock
        }
        try {
            val profile = UserProfile.from(
                apiCall { userApi.me() }.unwrap("профиль пользователя")
            )
            _state.value = if (profile.role.approved) {
                // Одна подписка на всё приложение и до любого экрана: чат, открытый пушем мимо
                // контактов, иначе остался бы без живых сообщений. Повторный вызов ничего не делает.
                realtime.start()
                AppSession.Active(profile)
            } else {
                AppSession.AwaitingApproval(profile)
            }
        } catch (e: Throwable) {
            when (val api = e.toApiException()) {
                // Обновление уже не помогло — токены вычищены, поток хранилища доведёт до входа.
                is ApiException.Unauthorized -> _state.value = AppSession.SignedOut
                is ApiException.Offline ->
                    if (_state.value is AppSession.Loading) {
                        _state.value = AppSession.Unavailable(api.text)
                    }
                else -> _state.value = AppSession.Unavailable(api.text)
            }
        }
    }
}
