package ru.agimate.mobile.core.network

/**
 * Порт доступа к токенам, который нужен Ktor-плагину авторизации.
 *
 * Существует, чтобы `core/network` не зависел от `core/auth`: плагину хватает «текущий токен» и
 * «обновить по протухшему», а single-flight, условная запись и разбор ответов обновления живут в
 * реализации — `TokenRefresher` из `core/auth`.
 */
interface AuthTokenProvider {
    fun currentAccessToken(): String?

    suspend fun refreshTokens(staleAccessToken: String?): RefreshOutcome
}

/** Исход обновления токенов с точки зрения сетевого плагина. */
sealed interface RefreshOutcome {
    /** Есть свежий access — исходный запрос можно повторить. */
    data class Refreshed(val accessToken: String) : RefreshOutcome

    /** 403/401: сессия отозвана, истекла или токен предъявлен после ротации. Вход заново. */
    data object SessionDead : RefreshOutcome

    /** Связи нет. Токены целы, разлогинивать нельзя. */
    data object Offline : RefreshOutcome

    /** Токенов в хранилище нет — обновляться нечем. */
    data object NotSignedIn : RefreshOutcome
}
