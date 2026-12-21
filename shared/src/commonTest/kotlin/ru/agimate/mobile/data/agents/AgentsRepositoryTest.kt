package ru.agimate.mobile.data.agents

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Слэш на конце `GET .../starters/` значим — без него 404. Подсказки агента и карточка с его типом
 * уходят параллельно, поэтому ответы раздаются по пути, а не очередью.
 */
class AgentsRepositoryTest {

    private lateinit var client: HttpClient
    private lateinit var repository: AgentsRepository
    private val names = AgentNames()
    private var agentType = "GENERIC"
    private var hideCode = 200

    @BeforeTest
    fun setUp() {
        client = mockClient({ request -> route(request) })
        repository = AgentsRepository(AgentsApi(client), names)
    }

    private suspend fun MockRequestHandleScope.route(request: HttpRequestData): HttpResponseData =
        when (request.url.encodedPath) {
            "/control/manage/agents/a1" -> if (request.method.value == "PATCH") {
                jsonResponse("""{"response":{"id":"a1","name":"Луна","type":"$agentType"}}""")
            } else {
                jsonResponse("""{"response":{"id":"a1","name":"Селена","type":"$agentType"}}""")
            }
            "/control/manage/agents/a1/starters/" -> jsonResponse(STARTERS)
            "/control/manage/agents/a1/starters/hidden" ->
                if (hideCode == 200) {
                    jsonResponse("""{"response":null}""")
                } else {
                    status(hideCode, """{"error":{"message":"gone"}}""")
                }
            else -> status(404)
        }

    @Test
    fun `a chat agent gets its greeting and the starters in server order`() = runTest {
        val starters = repository.forChat("a1")!!

        assertEquals("Я Селена — астролог и таролог.", starters.greeting)
        assertEquals(
            listOf("Вытяни карту дня", "Построй мою натальную карту"),
            starters.items.map { it.text },
        )
        assertFalse(starters.items[0].hideable)
        assertTrue(starters.items[1].hideable)
    }

    @Test
    fun `agents with an external brain get no starters`() = runTest {
        agentType = "MCP"
        assertNull(repository.forChat("a1"))
        agentType = "WEBHOOK"
        assertNull(repository.forChat("a1"))
    }

    @Test
    fun `hiding addresses the starter by its binding and text`() = runTest {
        repository.hide("a1", Starter("Построй мою натальную карту", "s1", "Астрология"))

        val request = capturedRequests(client)
            .first { it.url.encodedPath == "/control/manage/agents/a1/starters/hidden" }
        assertEquals("POST", request.method.value)
        assertEquals(
            """{"agentSkillId":"s1","text":"Построй мою натальную карту"}""",
            request.bodyText(),
        )
    }

    @Test
    fun `renaming patches only the name`() = runTest {
        repository.rename("a1", "Луна")

        val request = capturedRequests(client).first { it.method.value == "PATCH" }
        assertEquals("/control/manage/agents/a1", request.url.encodedPath)
        assertEquals("""{"name":"Луна"}""", request.bodyText())
    }

    @Test
    fun `a renamed agent reaches the screens that hold its old name`() = runTest {
        repository.rename("a1", "Луна")
        assertEquals("Луна", names.of("a1").first())
    }

    @Test
    fun `a starter the skill no longer has counts as hidden`() = runTest {
        hideCode = 404
        repository.hide("a1", Starter("Построй мою натальную карту", "s1", "Астрология"))
    }

    private companion object {
        val STARTERS = """
            {"response":{
              "greeting":"Я Селена — астролог и таролог.",
              "starters":[
                {"id":"o1","agentSkillId":null,"skillTitle":null,"text":"Вытяни карту дня"},
                {"id":null,"agentSkillId":"s1","skillTitle":"Астрология","text":"Построй мою натальную карту"}]}}
        """.trimIndent()
    }
}
