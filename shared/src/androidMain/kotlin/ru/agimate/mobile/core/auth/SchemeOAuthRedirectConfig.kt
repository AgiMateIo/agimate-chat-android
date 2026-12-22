package ru.agimate.mobile.core.auth

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import ru.agimate.mobile.core.platform.AppConfig

/**
 * Android-сторона возврата: адрес фиксирован и выбирается флагом App Link, а колбэк приходит
 * через ОС в `AppHost.onDeepLink`, поэтому собственного приёмника и потока событий нет.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SchemeOAuthRedirectConfig @Inject constructor(
    private val config: AppConfig,
) : OAuthRedirectConfig {

    override suspend fun openRound(): String = AuthConfig.redirectUri(config.useAppLink)

    override fun closeRound() = Unit

    override val callbacks: Flow<String> = emptyFlow()

    override val acceptsLoopbackRedirects: Boolean = false
}
