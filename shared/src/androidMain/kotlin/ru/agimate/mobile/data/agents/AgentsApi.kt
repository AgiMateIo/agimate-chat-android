package ru.agimate.mobile.data.agents

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import ru.agimate.mobile.core.network.ApiEnvelope

interface AgentsApi {

    /** Не постраничный список. Сортировать по `sortOrder`. */
    @GET("control/manage/agent-presets/")
    suspend fun presets(): ApiEnvelope<List<AgentPresetDto>>

    @GET("control/manage/taxonomy/")
    suspend fun taxonomy(): ApiEnvelope<TaxonomyDto>

    @POST("control/manage/agents/")
    suspend fun createAgent(@Body body: CreateAgentRequest): ApiEnvelope<AgentCreatedDto>

    /**
     * Привязка навыка ничего не открывает — навык лишь объявляет, с каким коннектором работает.
     * Пока коннектор не открыт этим вызовом, навык считается неудовлетворённым и агенту не отдаётся
     * **вовсе**: ни тулов, ни текста навыка. Идемпотентен: повтор возвращает ту же привязку.
     */
    @POST("control/manage/agents/{agentId}/connections/")
    suspend fun bindConnector(
        @Path("agentId") agentId: String,
        @Body body: BindConnectorRequest,
    ): ApiEnvelope<AgentConnectionDto>

    @GET("control/manage/agents/{agentId}")
    suspend fun agent(@Path("agentId") agentId: String): ApiEnvelope<AgentDto>

    /** Частичная правка: пишутся только присланные поля. Ответ — карточка агента. */
    @PATCH("control/manage/agents/{agentId}")
    suspend fun patchAgent(
        @Path("agentId") agentId: String,
        @Body body: RenameAgentRequest,
    ): ApiEnvelope<AgentDto>

    /** Порядок уже серверный: свои подсказки агента, затем навыков в порядке привязки. */
    @GET("control/manage/agents/{agentId}/starters/")
    suspend fun starters(@Path("agentId") agentId: String): ApiEnvelope<AgentStartersDto>

    /** Повтор — не ошибка. `404` — у навыка такой подсказки уже нет. */
    @POST("control/manage/agents/{agentId}/starters/hidden")
    suspend fun hideStarter(
        @Path("agentId") agentId: String,
        @Body body: HideStarterRequest,
    ): ApiEnvelope<String?>
}
