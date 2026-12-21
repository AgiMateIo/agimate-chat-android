package ru.agimate.mobile.core.network

import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentType
import io.ktor.utils.io.cancel
import kotlinx.io.IOException

/**
 * Отсекает ответы, пришедшие не от нашего API.
 *
 * Портал гостиничного или аэропортового Wi-Fi перехватывает запрос и отвечает **200 и страницей
 * входа**. Формально это успех, и разбор доходит до сериализатора, который на первом же `<` бросает
 * `SerializationException` — исключение, которого не ждёт никто: у `apiCall` в перехвате только
 * ввод-вывод и HTTP-ошибки, у обновления токенов — тоже. Дальше оно уходит в чужой поток и убивает
 * процесс. То же делает балансировщик, отдающий свою страницу вместо ответа сервиса.
 *
 * Поэтому подмена распознаётся там, где она случилась, — на транспорте, — и переводится в понятие,
 * которое остальной код уже умеет обрабатывать: связи нет. Это правда и по сути: до сервера запрос
 * не дошёл, а токены целы и разлогинивать по такому нельзя.
 *
 * Смотрим только на тип содержимого и только у успешных ответов. Тело не читаем: у скачивания
 * вложений свой клиент без плагинов, но и здесь платить буферизацией за проверку незачем.
 * Ответ без тела (`204`) законен и проходит.
 */
fun foreignResponsePlugin(): ClientPlugin<Unit> = createClientPlugin("AgiForeignResponse") {
    on(Send) { request ->
        val call = proceed(request)
        val response = call.response
        if (response.status.value !in 200..299) return@on call

        val type = response.contentType()
        if (type == null || type.withoutParameters().contentSubtype.equals("json", ignoreCase = true)) {
            return@on call
        }

        // Тело закрываем сами: дальше по цепочке его уже никто не возьмёт, а незакрытое держит
        // соединение вне пула.
        response.bodyAsChannel().cancel()
        throw IOException("ответ не от API: ${response.status.value}, Content-Type $type")
    }
}
