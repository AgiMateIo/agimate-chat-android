package ru.agimate.mobile.core.network

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import ru.agimate.mobile.core.platform.HttpEngine

/** iOS-поставка движка Ktor на `ktor-client-darwin` (`NSURLSession`). */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosHttpEngine @Inject constructor() : HttpEngine {
    override fun create(): HttpClientEngine = Darwin.create {}
}
