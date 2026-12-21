package ru.agimate.mobile.core.network

import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.Url

/**
 * Подставляет настоящий origin бэкенда в каждый запрос.
 *
 * Заглушка в адресе нужна только чтобы собрать запрос; схема, хост и порт берутся из
 * [OriginProvider] на каждой попытке — в том числе для повторов, поэтому плагин стоит снаружи
 * [authPlugin] и [acceptLanguagePlugin], но внутри [retryPlugin].
 */
fun originPlugin(origins: OriginProvider): ClientPlugin<Unit> = createClientPlugin("AgiOrigin") {
    on(Send) { request ->
        val origin = Url(origins.current)
        request.url.protocol = origin.protocol
        request.url.host = origin.host
        request.url.port = origin.port
        proceed(request)
    }
}
