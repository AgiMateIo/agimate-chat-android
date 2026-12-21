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
import ru.agimate.mobile.core.platform.SecretCipher
import ru.agimate.mobile.core.platform.SettingsStore

/**
 * Токены на диске: шифротекст в [SettingsStore], ключ — за платформенным [SecretCipher]
 * (на Android — Keystore, откуда ключ не выходит; на desktop — файл ключа только для владельца).
 * Авто-бэкап выключен в манифесте (`allowBackup="false"` плюс правила извлечения): иначе файл
 * уехал бы в облако и приехал на другое устройство, где ключа нет, — и это в лучшем случае.
 *
 * Имена файла и ключа, алиас и формат `access|refresh|session|renewAt` — часть формата хранения:
 * после обновления токены обязаны читаться оттуда же.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class KeystoreTokenStore @Inject constructor(
    private val settings: SettingsStore,
    private val cipher: SecretCipher,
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
        if (loaded) return state.value

        val encoded = settings.getString(FILE, KEY_PAYLOAD)
        state.value = encoded
            ?.let { cipher.decrypt(KEY_ALIAS, it) }
            ?.split(SEPARATOR)
            // Три поля — пара, сохранённая до того, как рядом лёг срок обновления. Читается как
            // «срок неизвестен»: обновление по 401 работало и без него, и выбрасывать живой вход
            // ради нового поля незачем.
            ?.takeIf { it.size == 3 || it.size == 4 }
            ?.let {
                AuthTokens(
                    accessToken = it[0],
                    refreshToken = it[1],
                    sessionId = it[2],
                    renewAtMillis = it.getOrNull(3)?.toLongOrNull() ?: 0,
                )
            }

        if (encoded != null && state.value == null) {
            // Расшифровать не смогли — держать нечитаемый мусор незачем.
            wipe()
        }
        loaded = true
        return state.value
    }

    override fun save(tokens: AuthTokens) = synchronized(lock) {
        val packed = listOf(
            tokens.accessToken,
            tokens.refreshToken,
            tokens.sessionId,
            tokens.renewAtMillis.toString(),
        ).joinToString(SEPARATOR)
        // commit(), а не apply(): новая пара обязана лежать на диске до следующего запроса —
        // потерять её при ротации значит остаться с токеном, которого на сервере уже нет.
        settings.putString(FILE, KEY_PAYLOAD, cipher.encrypt(KEY_ALIAS, packed), sync = true)
        loaded = true
        state.value = tokens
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
