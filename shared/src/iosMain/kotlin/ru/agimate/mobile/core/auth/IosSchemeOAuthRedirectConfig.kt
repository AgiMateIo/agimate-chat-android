package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow

/**
 * iOS-биндинг [OAuthRedirectConfig]: делегирует координатору [IosOAuthCoordinator], который ведёт
 * один круг `ASWebAuthenticationSession` и доставляет колбэк в [callbacks].
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosSchemeOAuthRedirectConfig @Inject constructor(
    private val coordinator: IosOAuthCoordinator,
) : OAuthRedirectConfig {
    override suspend fun openRound(): String = coordinator.openRound()

    override fun closeRound() = coordinator.closeRound()

    override val callbacks: Flow<String> get() = coordinator.callbacks

    override val acceptsLoopbackRedirects: Boolean get() = coordinator.acceptsLoopbackRedirects
}
