package ru.agimate.mobile.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.json.Json

/**
 * Одна настройка Json на весь проект: ей же разбираются тела ошибок, поэтому держать её в двух
 * местах нельзя — разъедутся.
 *
 * `ignoreUnknownKeys` обязателен: бэкенд добавляет поля в листинги, не ломая старых клиентов, и
 * падать на незнакомом ключе значит ломаться от совместимого изменения.
 */
val ApiJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = false
    isLenient = false
    coerceInputValues = true
}

/**
 * Обёртка вокруг вызова API: превращает транспортные исключения в [ApiException], на которые
 * умеют реагировать экраны.
 *
 * HTTP-ошибки к этому моменту уже разобраны [requestApi] в `ApiException.of`; здесь остаётся
 * ввод-вывод, который не превратился в ответ (обрыв, подменённый портал). Отмена не ошибка и
 * наружу уходит как есть, чтобы корутину можно было остановить.
 */
suspend fun <T> apiCall(block: suspend () -> T): T =
    try {
        block()
    } catch (e: ApiException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw ApiException.Offline(e)
    }
