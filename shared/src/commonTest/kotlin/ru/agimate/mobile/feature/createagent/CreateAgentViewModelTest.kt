package ru.agimate.mobile.feature.createagent

import io.ktor.client.HttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.data.agents.AgentsApi
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Мастер обязан не только создать агента с навыками пресета, но и открыть их коннекторы: привязка
 * навыка сама ничего не открывает, а навык с неоткрытым коннектором сервер считает
 * неудовлетворённым и агенту не отдаёт вовсе. Пропущенный шаг виден только в разговоре — агент
 * молча ведёт себя как пустой, — поэтому цепочка запросов зафиксирована тестом.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CreateAgentViewModelTest {

    private lateinit var client: HttpClient
    private lateinit var api: AgentsApi

    /** Сколько первых открытий коннектора уронить: так проверяется повтор после ошибки. */
    private var bindFailures = 0

    private var presets = PRESETS

    private var taxonomyFails = false

    @BeforeTest
    fun setUp() {
        client = mockClient({ request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/agent-presets/") -> jsonResponse(presets)
                path.endsWith("/taxonomy/") -> if (taxonomyFails) {
                    status(500)
                } else {
                    jsonResponse(TAXONOMY)
                }
                path.endsWith("/connections/") -> if (bindFailures-- > 0) {
                    status(503)
                } else {
                    jsonResponse("""{"response":{"id":"binding-1"}}""")
                }
                path.endsWith("/agents/") -> jsonResponse(CREATED)
                else -> status(404)
            }
        })
        api = AgentsApi(client)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun requests() = capturedRequests(client)

    private suspend fun readyViewModel(): CreateAgentViewModel {
        val vm = CreateAgentViewModel(api)
        val preset = vm.state.first { it.presets.isNotEmpty() }.presets.single()
        vm.select(preset)
        return vm
    }

    @Test
    fun `creation binds the preset skills and opens their connectors`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = readyViewModel()

        val created = CompletableDeferred<CreatedAgent>()
        vm.create { created.complete(it) }
        val result = created.await()

        assertEquals("agent-1", result.agentId)
        assertEquals("Личный ассистент", result.agentName)

        // Словарь грузится параллельно с галереей, и место его запроса в очереди не определено.
        val calls = requests().filterNot { it.url.encodedPath.endsWith("/taxonomy/") }
        assertEquals(
            listOf(
                "/control/manage/agent-presets/",
                "/control/manage/agents/",
                "/control/manage/agents/agent-1/connections/",
                "/control/manage/agents/agent-1/connections/",
            ),
            calls.map { it.url.encodedPath },
            "сессию создаёт сам чат лениво, а не мастер",
        )

        val create = calls[1].bodyText()
        assertTrue(create.contains(""""skillIds":["s-time","s-memory"]"""), create)
        assertTrue(create.contains(""""presetName":"personal-assistant""""), create)
        assertTrue(create.contains(""""type":"GENERIC""""), create)

        // Коннектор открывается по коду: инстанс внутреннего один на пользователя, и до первой
        // привязки id у него ещё нет — его подставляет сервер.
        assertEquals("""{"connectorCode":"time"}""", calls[2].bodyText())
        assertEquals("""{"connectorCode":"persist-memory"}""", calls[3].bodyText())
    }

    @Test
    fun `retry after a failed connector does not create a second agent`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        bindFailures = 1
        val vm = readyViewModel()

        vm.create { }
        val failed = vm.state.first { it.createError != null }
        assertNotNull(failed.createdAgentId)

        val created = CompletableDeferred<CreatedAgent>()
        vm.create { created.complete(it) }
        assertEquals("agent-1", created.await().agentId)

        val creates = requests().count { it.url.encodedPath == "/control/manage/agents/" }
        assertEquals(1, creates)
    }

    @Test
    fun `gallery offers only generic presets`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        presets = MIXED_PRESETS
        val vm = CreateAgentViewModel(api)

        val shown = vm.state.first { !it.loading }.presets
        assertEquals(listOf("personal-assistant", "untyped"), shown.map { it.name })
    }

    @Test
    fun `gallery is split into dictionary sections`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        presets = MIXED_PRESETS
        val vm = CreateAgentViewModel(api)

        val sections = vm.state.first { !it.loading }.sections
        assertEquals(
            listOf("Дом и быт" to listOf("personal-assistant"), "Прочее" to listOf("untyped")),
            sections.map { it.label to it.presets.map { p -> p.name } },
        )
    }

    @Test
    fun `a failed dictionary leaves the gallery as one list`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        presets = MIXED_PRESETS
        taxonomyFails = true
        val vm = CreateAgentViewModel(api)

        val state = vm.state.first { !it.loading }
        assertEquals(null, state.error)
        assertEquals(listOf<String?>(null), state.sections.map { it.label })
        assertEquals(2, state.sections.single().presets.size)
    }

    private companion object {
        const val PRESETS = """
            {"response":[{"id":"p-1","name":"personal-assistant","title":"Личный ассистент",
            "description":"Помощник на каждый день","instructions":"Ты — личный ассистент.",
            "skills":[{"id":"s-time","name":"time"},{"id":"s-memory","name":"persist-memory"}],
            "connectorCodes":["time","persist-memory"],"agentType":"GENERIC","sortOrder":0,
            "enabled":true}]}
        """

        const val MIXED_PRESETS = """
            {"response":[
            {"id":"p-1","name":"personal-assistant","agentType":"GENERIC","category":"HOME","sortOrder":0,
            "enabled":true},
            {"id":"p-2","name":"webhook-bot","agentType":"WEBHOOK","sortOrder":1,"enabled":true},
            {"id":"p-3","name":"untyped","sortOrder":2,"enabled":true},
            {"id":"p-4","name":"mcp-bot","agentType":"MCP","sortOrder":3,"enabled":true}]}
        """

        const val TAXONOMY = """
            {"response":{"categories":[{"code":"PLATFORM","label":"Платформа"},
            {"code":"HOME","label":"Дом и быт"},{"code":"OTHER","label":"Прочее"}],"tagGroups":[]}}
        """

        const val CREATED = """
            {"response":{"agent":{"id":"agent-1","name":"Личный ассистент"},"fullKey":"agk_secret"}}
        """
    }
}
