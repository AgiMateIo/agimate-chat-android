package ru.agimate.mobile.data.agents

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.core.network.envelope
import ru.agimate.mobile.core.network.requestApi
import ru.agimate.mobile.core.network.pathSegment

@SingleIn(AppScope::class)
class AgentsApi @Inject constructor(
    @param:AuthedClient private val client: HttpClient,
) {

    /** Не постраничный список. Сортировать по `sortOrder`. */
    suspend fun presets(): ApiEnvelope<List<AgentPresetDto>> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/agent-presets/",
            decode = { text ->
                ApiJson.decodeFromString(
                    ApiEnvelope.serializer(ListSerializer(AgentPresetDto.serializer())),
                    text,
                )
            },
        )

    suspend fun taxonomy(): ApiEnvelope<TaxonomyDto> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/taxonomy/",
            decode = envelope(TaxonomyDto.serializer()),
        )

    suspend fun createAgent(body: CreateAgentRequest): ApiEnvelope<AgentCreatedDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/agents/",
            body = ApiJson.encodeToString(CreateAgentRequest.serializer(), body),
            decode = envelope(AgentCreatedDto.serializer()),
        )

    /**
     * Привязка навыка ничего не открывает — навык лишь объявляет, с каким коннектором работает.
     * Пока коннектор не открыт этим вызовом, навык считается неудовлетворённым и агенту не отдаётся
     * **вовсе**: ни тулов, ни текста навыка. Идемпотентен: повтор возвращает ту же привязку.
     */
    suspend fun bindConnector(
        agentId: String,
        body: BindConnectorRequest,
    ): ApiEnvelope<AgentConnectionDto> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/agents/${pathSegment(agentId)}/connections/",
            body = ApiJson.encodeToString(BindConnectorRequest.serializer(), body),
            decode = envelope(AgentConnectionDto.serializer()),
        )

    suspend fun agent(agentId: String): ApiEnvelope<AgentDto> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/agents/${pathSegment(agentId)}",
            decode = envelope(AgentDto.serializer()),
        )

    /** Частичная правка: пишутся только присланные поля. Ответ — карточка агента. */
    suspend fun patchAgent(
        agentId: String,
        body: RenameAgentRequest,
    ): ApiEnvelope<AgentDto> =
        requestApi(
            client = client,
            method = HttpMethod.Patch,
            path = "control/manage/agents/${pathSegment(agentId)}",
            body = ApiJson.encodeToString(RenameAgentRequest.serializer(), body),
            decode = envelope(AgentDto.serializer()),
        )

    /** Порядок уже серверный: свои подсказки агента, затем навыков в порядке привязки. */
    suspend fun starters(agentId: String): ApiEnvelope<AgentStartersDto> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/agents/${pathSegment(agentId)}/starters/",
            decode = envelope(AgentStartersDto.serializer()),
        )

    /** Повтор — не ошибка. `404` — у навыка такой подсказки уже нет. */
    suspend fun hideStarter(
        agentId: String,
        body: HideStarterRequest,
    ): ApiEnvelope<String?> =
        requestApi(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/agents/${pathSegment(agentId)}/starters/hidden",
            body = ApiJson.encodeToString(HideStarterRequest.serializer(), body),
            decode = { text ->
                ApiJson.decodeFromString(
                    ApiEnvelope.serializer(String.serializer().nullable),
                    text,
                )
            },
        )
}
