package ru.agimate.mobile.core.network

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import okhttp3.Interceptor
import okhttp3.Response
import ru.agimate.mobile.core.auth.TokenStore

/**
 * `Authorization: Bearer <accessToken>` к обоим сервисам — токен один и тот же.
 */
@SingleIn(AppScope::class)
class AuthInterceptor @Inject constructor(
    private val store: TokenStore,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = store.load()?.accessToken ?: return chain.proceed(request)
        return chain.proceed(
            request.newBuilder()
                .header("Authorization", "Bearer $token")
                .build()
        )
    }
}
