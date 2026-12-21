package ru.agimate.mobile.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import ru.agimate.mobile.core.auth.AuthTokens
import ru.agimate.mobile.core.auth.TokenStore

/** Keystore на JVM недоступен, поэтому в тестах хранилище держится в памяти. */
class FakeTokenStore(
    initial: AuthTokens?,
    /** Зовётся после очистки: тест порядка действий может записать её в общий журнал. */
    private val onClear: (() -> Unit)? = null,
) : TokenStore {

    private val state = MutableStateFlow(initial)
    var saveCount: Int = 0
        private set
    var cleared: Boolean = false
        private set

    override val tokens: StateFlow<AuthTokens?> = state

    override fun load(): AuthTokens? = state.value

    override fun save(tokens: AuthTokens) {
        saveCount++
        state.value = tokens
    }

    override fun clear() {
        cleared = true
        state.value = null
        onClear?.invoke()
    }
}
