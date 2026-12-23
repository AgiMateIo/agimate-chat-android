package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.platform.SecretCipher
import ru.agimate.mobile.core.platform.SettingsStore

/**
 * Токены на диске: шифротекст в [SettingsStore], ключ — за платформенным [SecretCipher]
 * (на Android — Keystore, откуда ключ не выходит; на desktop — файл ключа только для владельца).
 * Авто-бэкап выключен в манифесте (`allowBackup="false"` плюс правила извлечения): иначе файл
 * уехал бы в облако и приехал на другое устройство, где ключа нет, — и это в лучшем случае.
 *
 * Пара привязана к адресу сервера, который её выдал: при смене адреса старые токены
 * выбрасываются, а не уезжают на чужой сервер. Метка хранится рядом с ними — пятым полем.
 *
 * Имена файла и ключа, алиас и формат `access|refresh|session|renewAt|origin` — часть формата
 * хранения: после обновления токены обязаны читаться оттуда же.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class KeystoreTokenStore @Inject constructor(
    private val settings: SettingsStore,
    private val cipher: SecretCipher,
    private val origins: OriginProvider,
) : TokenStore {

    private val lock = SynchronizedObject()
    private val state = MutableStateFlow<AuthTokens?>(null)
    private var loaded = false

    override val tokens: StateFlow<AuthTokens?>
        get() {
            load()
            return state.asStateFlow()
        }

    override fun load(): AuthTokens? = synchronized(lock) {
        if (loaded) {
            val cached = state.value
            // Адрес сменили — в том числе мимо выхода: прежняя пара новому серверу не наша.
            if (cached != null && cached.origin != origins.current) {
                wipe()
                state.value = null
            }
            return state.value
        }

        val encoded = settings.getString(FILE, KEY_PAYLOAD)
        val fields = encoded
            ?.let { cipher.decrypt(KEY_ALIAS, it) }
            ?.split(SEPARATOR)
            // Три поля — пара, сохранённая до того, как рядом лёг срок обновления, четыре — до
            // появления метки адреса. Срок читается как «неизвестен», метка — как текущий адрес:
            // обновление по 401 работало и без срока, а выкидывать живой вход ради нового поля
            // незачем. Метка сразу дописывается на диск, чтобы при смене адреса пара не досталась
            // новому серверу.
            ?.takeIf { it.size in 3..5 }
        state.value = fields
            ?.let {
                AuthTokens(
                    accessToken = it[0],
                    refreshToken = it[1],
                    sessionId = it[2],
                    renewAtMillis = it.getOrNull(3)?.toLongOrNull() ?: 0,
                    origin = it.getOrNull(4)?.takeIf(String::isNotEmpty) ?: origins.current,
                )
            }
            ?.takeIf { it.origin == origins.current }

        val loadedTokens = state.value
        when {
            encoded != null && loadedTokens == null -> {
                // Расшифровать не смогли или токены от прежнего адреса — держать это незачем.
                wipe()
            }
            loadedTokens != null && fields != null && fields.size < 5 -> persist(loadedTokens)
        }
        loaded = true
        return loadedTokens
    }

    override fun save(tokens: AuthTokens) = synchronized(lock) {
        // Обновление, начатое на прежнем адресе и завершившееся уже после смены, приносит пару
        // чужого сервера — не записываем её под новым адресом.
        val boundOrigin = tokens.origin.ifEmpty { origins.current }
        if (boundOrigin != origins.current) return

        val bound = tokens.copy(origin = boundOrigin)
        persist(bound)
        loaded = true
        state.value = bound
    }

    private fun persist(tokens: AuthTokens) {
        val packed = listOf(
            tokens.accessToken,
            tokens.refreshToken,
            tokens.sessionId,
            tokens.renewAtMillis.toString(),
            tokens.origin,
        ).joinToString(SEPARATOR)
        // commit(), а не apply(): новая пара обязана лежать на диске до следующего запроса —
        // потерять её при ротации значит остаться с токеном, которого на сервере уже нет.
        settings.putString(FILE, KEY_PAYLOAD, cipher.encrypt(KEY_ALIAS, packed), sync = true)
    }

    /** 403 на обновлении — стирать всё разом. */
    override fun clear() = synchronized(lock) {
        wipe()
        loaded = true
        state.value = null
    }

    private fun wipe() {
        settings.clear(FILE, sync = true)
        cipher.dropKey(KEY_ALIAS)
    }

    private companion object {
        const val FILE = "agimate.auth"
        const val KEY_PAYLOAD = "payload"
        const val KEY_ALIAS = "agimate.tokens.v1"

        /** Токены — base64url JWT и UUID, символа `|` в них не бывает. */
        const val SEPARATOR = "|"
    }
}
