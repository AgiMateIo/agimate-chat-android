package ru.agimate.mobile.data.views

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.builtins.ListSerializer
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.core.network.envelope
import ru.agimate.mobile.core.network.requestApi
import ru.agimate.mobile.core.network.pathSegment

/**
 * Эндпойнты вью агента. Слэш на конце есть только у списка — без него сервер отвечает `404`.
 */
@SingleIn(AppScope::class)
class ViewsApi @Inject constructor(
    @param:AuthedClient private val client: HttpClient,
) {

    /** Список собирается бэкендом из каталога тулов агента: привязок и ABAC, — сама модель его не видит. */
    suspend fun views(agentId: String): ApiEnvelope<List<AgentViewDto>> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/agents/${pathSegment(agentId)}/views/",
            decode = { text ->
                ApiJson.decodeFromString(
                    ApiEnvelope.serializer(ListSerializer(AgentViewDto.serializer())),
                    text,
                )
            },
        )

    /** [uri] — `ui://…`; кодируется как обычный query-параметр. */
    suspend fun content(
        agentId: String,
        connectionId: String,
        uri: String,
    ): ApiEnvelope<AgentViewContentDto> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/agents/${pathSegment(agentId)}/views/content",
            query = mapOf("connectionId" to connectionId, "uri" to uri),
            decode = envelope(AgentViewContentDto.serializer()),
        )

    /** Вызов исполняется от имени агента — с ABAC и видимостью тула. */
    suspend fun callTool(
        agentId: String,
        body: ViewToolCallRequest,
    ): ApiEnvelope<ViewToolCallResultDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/agents/${pathSegment(agentId)}/views/tools/call",
            body = ApiJson.encodeToString(ViewToolCallRequest.serializer(), body),
            decode = envelope(ViewToolCallResultDto.serializer()),
        )

    /**
     * Разрешение вызова в его вью. Путь принадлежит сессии, но потребитель — вью: страница, вход и
     * результат нужны только ей. Держим здесь, чтобы `ViewsRepository` не зависел от `WebchatApi`.
     */
    suspend fun toolCall(
        sessionId: String,
        toolCallId: String,
    ): ApiEnvelope<SessionToolCallDto> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/sessions/${pathSegment(sessionId)}/tool-calls/${pathSegment(toolCallId)}",
            decode = envelope(SessionToolCallDto.serializer()),
        )
}
