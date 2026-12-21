package ru.agimate.mobile.core.platform

import io.ktor.client.engine.HttpClientEngine

/**
 * Движок HTTP-клиента, который платформа поставляет в общий код.
 *
 * Ktor умеет собрать клиент на любом движке, но сама фабрика движка платформенная: Android и
 * desktop берут OkHttp, тесты — MockEngine. Общему коду достаточно этого узкого шва.
 *
 * Временная Android-реализация — `OkHttpHttpEngine` (Ktor OkHttp).
 */
fun interface HttpEngine {
    fun create(): HttpClientEngine
}
