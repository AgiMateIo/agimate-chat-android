package ru.agimate.mobile.core.network

import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.util.AttributeKey
import io.ktor.utils.io.cancel
import kotlinx.coroutines.CancellationException
import ru.agimate.mobile.core.auth.TokenRefresher
import ru.agimate.mobile.core.auth.TokenStore

private val AuthRetried = AttributeKey<Boolean>("AgimateAuthRetried")

/**
 * `Authorization: Bearer <accessToken>` на каждую попытку и один повтор по 401 через
 * [TokenRefresher].
 *
 * Заголовок подставляется заново перед каждой отправкой: после повтора [retryPlugin] у запроса
 * должен быть свежий токен, а не копия просроченного. Обновление однопоточное и живёт в
 * [TokenRefresher]; здесь только точка входа со стороны Ktor.
 *
 * Повторяются и `GET`, и `POST`/multipart: тело берётся из того же билдера запроса. Второй 401
 * на запрос обновление не запускает — это помнит атрибут запроса, иначе каждый круг только утроил
 * бы трафик.
 */
fun authPlugin(store: TokenStore, refresher: TokenRefresher): ClientPlugin<Unit> =
    createClientPlugin("AgiAuth") {
        on(Send) { request ->
            val token = store.load()?.accessToken
            if (token != null) {
                request.headers[HttpHeaders.Authorization] = "Bearer $token"
            } else {
                request.headers.remove(HttpHeaders.Authorization)
            }

            var call = proceed(request)
            if (call.response.status != HttpStatusCode.Unauthorized ||
                request.attributes.contains(AuthRetried)
            ) {
                return@on call
            }

            // Как и в прежнем OkHttp-аутентификаторе: всё, что вылетит из обновления (кроме
            // отмены), — это «повторять нечем», и наружу должен уйти исходный 401.
            val stale = request.headers[HttpHeaders.Authorization]
                ?.removePrefix("Bearer ")
                ?.trim()
            val outcome = try {
                refresher.refresh(stale)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }

            if (outcome is TokenRefresher.Outcome.Refreshed) {
                call.response.bodyAsChannel().cancel()
                request.attributes.put(AuthRetried, true)
                request.headers[HttpHeaders.Authorization] = "Bearer ${outcome.accessToken}"
                call = proceed(request)
            }
            call
        }
    }
