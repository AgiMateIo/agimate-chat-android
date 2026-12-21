package ru.agimate.mobile.core.network

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.KSerializer

/**
 * Заглушка базы: настоящие схема, хост и порт подставляет [OriginProvider] через [originPlugin],
 * а адрес в dev меняется в рантайме. Путь запроса сохраняется как есть.
 */
internal const val PLACEHOLDER_BASE_URL = "http://origin.invalid/"

/** Полный адрес запроса от заглушки: хвостовой слэш пути сохраняется — он значим в API. */
internal fun HttpRequestBuilder.apiUrl(path: String) {
    url(PLACEHOLDER_BASE_URL.trimEnd('/') + "/" + path.trimStart('/'))
}

/**
 * Динамический сегмент пути как один сегмент: `/`, `?`, `#`, пробел и `%` кодируются, как это делал
 * Retrofit `@Path`. Идентификаторы приходят с сервера и не должны дробить маршрут или добавлять
 * query/fragment.
 */
internal fun pathSegment(value: String): String = value.encodeURLPathPart()

internal suspend fun <T> requestApi(
    client: HttpClient,
    method: HttpMethod,
    path: String,
    query: Map<String, String?> = emptyMap(),
    body: String? = null,
    decode: (String) -> ApiEnvelope<T>,
): ApiEnvelope<T> {
    val response = try {
        send(client, method, path, query, body)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw ApiException.Offline(e)
    }

    return try {
        if (response.status.value !in 200..299) {
            throw ApiException.of(response.status.value, parseApiErrorMessage(response.bodyAsText()))
        }
        decode(response.bodyAsText())
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw ApiException.Offline(e)
    }
}

/**
 * Отправка готового [OutgoingContent] — для multipart-загрузки. Обработка ошибок та же, что у
 * [requestApi]: не-2xx разбирается в [ApiException.of], обрыв связи — в [ApiException.Offline].
 */
internal suspend fun <T> requestApiContent(
    client: HttpClient,
    method: HttpMethod,
    path: String,
    content: OutgoingContent,
    decode: (String) -> ApiEnvelope<T>,
): ApiEnvelope<T> {
    val response = try {
        client.request {
            apiUrl(path)
            this.method = method
            setBody(content)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw ApiException.Offline(e)
    }

    return try {
        if (response.status.value !in 200..299) {
            throw ApiException.of(response.status.value, parseApiErrorMessage(response.bodyAsText()))
        }
        decode(response.bodyAsText())
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw ApiException.Offline(e)
    }
}

/** Ответ как есть, без разбора статуса — для обновления токенов, где важен сам код. */
internal data class RawResponse(val status: Int, val body: String)

internal suspend fun requestRaw(
    client: HttpClient,
    method: HttpMethod,
    path: String,
    body: String? = null,
): RawResponse =
    try {
        val response = send(client, method, path, emptyMap(), body)
        RawResponse(response.status.value, response.bodyAsText())
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw ApiException.Offline(e)
    }

private suspend fun send(
    client: HttpClient,
    method: HttpMethod,
    path: String,
    query: Map<String, String?>,
    jsonBody: String?,
): HttpResponse =
    client.request {
        apiUrl(path)
        this.method = method
        query.forEach { (key, value) -> if (value != null) parameter(key, value) }
        if (jsonBody != null) {
            contentType(ContentType.Application.Json)
            setBody(jsonBody)
        }
    }

/** Разбор конверта `{"response": …}` с одним телом. */
internal fun <T> envelope(serializer: KSerializer<T>): (String) -> ApiEnvelope<T> = { text ->
    ApiJson.decodeFromString(ApiEnvelope.serializer(serializer), text)
}

/** Разбор постраничного конверта `{"response":{"content":[…]}}`. */
internal fun <T> pageEnvelope(
    serializer: KSerializer<T>,
): (String) -> ApiEnvelope<PageEnvelope<T>> = { text ->
    ApiJson.decodeFromString(ApiEnvelope.serializer(PageEnvelope.serializer(serializer)), text)
}

/** Текст ошибки из `{"error":{"message":"…"}}`; неразбираемое тело — просто `null`. */
internal fun parseApiErrorMessage(body: String): String? {
    if (body.isBlank()) return null
    return runCatching {
        ApiJson.decodeFromString(ApiErrorEnvelope.serializer(), body).error?.message
    }.getOrNull()
}
