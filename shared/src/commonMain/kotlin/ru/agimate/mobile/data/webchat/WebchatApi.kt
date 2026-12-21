package ru.agimate.mobile.data.webchat

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.core.network.envelope
import ru.agimate.mobile.core.network.PageEnvelope
import ru.agimate.mobile.core.network.pageEnvelope
import ru.agimate.mobile.core.network.requestApi
import ru.agimate.mobile.core.network.pathSegment

/**
 * Переписки с агентами.
 *
 * Пакет назван по коннектору, а не по ресурсу, и имя выглядит устаревшим сильнее, чем оно есть:
 * `webchat` — живое значение `connectorCode`, которым сервер отличает эти переписки от
 * мессенджеров и IDE, и половина путей ниже по-прежнему с него начинается. Переименовать пакет в
 * `sessions` значит разойтись и с адресами внутри, и с содержимым: здесь ещё контакты и токены.
 *
 * Путей два семейства, и делятся они не по экранам, а по природе. Сама переписка — один ресурс
 * `/manage/sessions` независимо от того, чем она идёт: листинг, история, отметка прочтения и
 * закрытие общие для веб-чата, мессенджеров и IDE. В `/manage/webchat` остался только транспорт:
 * начать чат, отправить сообщение, список агентов как контактов.
 *
 * **Листинг сессий без `connectorCode` отдаёт все переписки пользователя**, а не только чаты: у
 * агента бывают сессии в мессенджерах и поток событий подключения вовсе без канала. Приложение
 * показывает только веб-чат, поэтому фильтр обязателен — см. [WebchatRepository.CONNECTOR_WEBCHAT].
 *
 * **Слэш в конце пути значим.** `GET .../sessions/` и `POST .../sessions` — разные маршруты, и
 * лишний или недостающий слэш даёт 404. Правило: путь, отдающий список, заканчивается слэшем.
 * Ниже пути выписаны точно — не «причёсывать».
 *
 * Загрузки здесь нет: файл — сущность control-api, а не вложение переписки, и грузится он через
 * [ru.agimate.mobile.data.files.FilesApi]. В сообщение уезжает только идентификатор.
 */
@SingleIn(AppScope::class)
class WebchatApi @Inject constructor(
    @param:AuthedClient private val client: HttpClient,
) {

    /**
     * Список агентов как контактов — один запрос на экран.
     *
     * Порядок серверный: по свежести переписки, агенты без чатов в хвосте. Пересортировывать на
     * клиенте нельзя — между страницами такой порядок не восстановить.
     */
    suspend fun contacts(
        page: Int,
        size: Int,
    ): ApiEnvelope<PageEnvelope<WebchatContactDto>> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/webchat/contacts/",
            query = mapOf("page" to page.toString(), "size" to size.toString()),
            decode = pageEnvelope(WebchatContactDto.serializer()),
        )

    /** Фильтры необязательны и комбинируются; порядок — свежая активность сверху. */
    suspend fun sessions(
        agentId: String,
        connectorCode: String,
        page: Int,
        size: Int,
    ): ApiEnvelope<PageEnvelope<WebchatSessionDto>> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/sessions/",
            query = mapOf(
                "agentId" to agentId,
                "connectorCode" to connectorCode,
                "page" to page.toString(),
                "size" to size.toString(),
            ),
            decode = pageEnvelope(WebchatSessionDto.serializer()),
        )

    /** Одна сессия — строка того же вида, что в листинге. */
    suspend fun session(sessionId: String): ApiEnvelope<WebchatSessionDto> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/sessions/${pathSegment(sessionId)}",
            decode = envelope(WebchatSessionDto.serializer()),
        )

    /**
     * Переименование. Перекрывает автоматический заголовок насовсем: вернуть сгенерированный из
     * первого сообщения нечем.
     */
    suspend fun renameSession(
        sessionId: String,
        body: RenameSessionRequest,
    ): ApiEnvelope<WebchatSessionDto> =
        requestApi(
            client = client,
            method = HttpMethod.Patch,
            path = "control/manage/sessions/${pathSegment(sessionId)}",
            body = ApiJson.encodeToString(RenameSessionRequest.serializer(), body),
            decode = envelope(WebchatSessionDto.serializer()),
        )

    /** Без слэша на конце — это создание, а не листинг. Ответ — строка вида листинга. */
    suspend fun startSession(body: StartSessionRequest): ApiEnvelope<WebchatSessionDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/webchat/sessions",
            body = ApiJson.encodeToString(StartSessionRequest.serializer(), body),
            decode = envelope(WebchatSessionDto.serializer()),
        )

    /** Закрытие. Гасит бейдж: сессия помечается прочитанной целиком. */
    suspend fun closeSession(sessionId: String): ApiEnvelope<WebchatSessionDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/sessions/${pathSegment(sessionId)}/close",
            decode = envelope(WebchatSessionDto.serializer()),
        )

    /** Порядок — от новых к старым: первая страница это конец переписки, листание вверх — `page+1`. */
    suspend fun messages(
        sessionId: String,
        page: Int,
        size: Int,
    ): ApiEnvelope<PageEnvelope<WebchatMessageDto>> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/sessions/${pathSegment(sessionId)}/messages/",
            query = mapOf("page" to page.toString(), "size" to size.toString()),
            decode = pageEnvelope(WebchatMessageDto.serializer()),
        )

    /**
     * Отправка синхронная: маршрутизация происходит внутри запроса, поэтому ошибка приходит сразу,
     * а не «принято, а потом упало».
     */
    suspend fun sendMessage(
        sessionId: String,
        body: SendMessageRequest,
    ): ApiEnvelope<SendMessageResponseDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/webchat/sessions/${pathSegment(sessionId)}/messages",
            body = ApiJson.encodeToString(SendMessageRequest.serializer(), body),
            decode = envelope(SendMessageResponseDto.serializer()),
        )

    /** Передаётся `id` строки, а не `messageId` — иначе 400. */
    suspend fun markRead(
        sessionId: String,
        body: MarkReadRequest,
    ): ApiEnvelope<String?> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/sessions/${pathSegment(sessionId)}/read",
            body = ApiJson.encodeToString(MarkReadRequest.serializer(), body),
            decode = { text ->
                ApiJson.decodeFromString(
                    ApiEnvelope.serializer(String.serializer().nullable),
                    text,
                )
            },
        )

    /** Токены на личный канал пользователя: `user:{userId}`. Одна подписка на всё приложение. */
    suspend fun userToken(): ApiEnvelope<CentrifugoTokenDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/centrifugo/token",
            decode = envelope(CentrifugoTokenDto.serializer()),
        )

    /**
     * Отмена по сессии, а не по запуску: отмена одного запуска позволит стартовать следующему из
     * очереди этой же сессии. Идемпотентна.
     */
    suspend fun cancelSession(sessionId: String): ApiEnvelope<CancelSessionDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/runs/sessions/${pathSegment(sessionId)}/cancel",
            decode = envelope(CancelSessionDto.serializer()),
        )
}
