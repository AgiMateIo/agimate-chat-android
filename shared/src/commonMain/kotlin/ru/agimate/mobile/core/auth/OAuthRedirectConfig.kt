package ru.agimate.mobile.core.auth

import kotlinx.coroutines.flow.Flow

/**
 * Платформенная сторона адреса возврата браузерного входа/привязки.
 *
 * Android отдаёт фиксированный redirect URI (`agimate://auth` или App Link), а колбэк приходит
 * через ОС в `AppHost.onDeepLink`. Desktop поднимает временный loopback-listener на один круг, и
 * пришедший на него валидный колбэк доставляется в [callbacks].
 */
interface OAuthRedirectConfig {
    /** Начать приём одного колбэка и вернуть точный redirect URI для этого круга. */
    suspend fun openRound(): String

    /** Прекратить приём колбэка текущего круга; повторный вызов безопасен. */
    fun closeRound()

    /** URL-ы колбэка, доставленные платформенным приёмником (desktop loopback). */
    val callbacks: Flow<String>

    /** Принимает ли платформа loopback-адреса возврата (desktop — да, Android — нет). */
    val acceptsLoopbackRedirects: Boolean
}
