package ru.agimate.mobile.core.network

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import ru.agimate.mobile.core.platform.HttpEngine

/** Desktop-поставка движка Ktor: OkHttp, как и на Android. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopHttpEngine @Inject constructor() : HttpEngine {
    override fun create(): HttpClientEngine = OkHttp.create {}
}
