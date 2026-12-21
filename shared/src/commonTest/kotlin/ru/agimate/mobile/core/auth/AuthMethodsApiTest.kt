package ru.agimate.mobile.core.auth

import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.network.unwrap

/**
 * Две ловушки этого экрана — обе в путях. Список способов входа отвечает 404 без слэша на конце, а
 * провайдер едет в круг строчными и в отвязку заглавными: перепутать регистр значит получить отказ
 * там, где всё остальное правильно.
 */
class AuthMethodsApiTest {

    private lateinit var client: HttpClient
    private lateinit var api: AuthMethodsApi
    private var response: MockHandler = { status(404) }

    @BeforeTest
    fun setUp() {
        client = mockClient({ request -> response(this, request) })
        api = AuthMethodsApi(client)
    }

    private fun ok(body: String) {
        response = { jsonResponse(body) }
    }

    @Test
    fun `the listing keeps its trailing slash`() = runTest {
        ok("""{"response":[]}""")
        api.methods()
        assertEquals("/user/auth/methods/", capturedRequests(client).single().url.encodedPath)
    }

    @Test
    fun `unlinking names the provider in upper case`() = runTest {
        ok("""{"response":"success"}""")
        api.unlinkProvider(AuthProvider.GITHUB.name)
        val request = capturedRequests(client).single()
        assertEquals("DELETE", request.method.value)
        assertEquals("/user/auth/methods/oauth/GITHUB", request.url.encodedPath)
    }

    @Test
    fun `a provider entry may keep no address`() = runTest {
        ok(
            """
            {"response":[
              {"kind":"OAUTH","provider":"GITHUB","title":"GitHub","addedAt":"2026-08-15 21:05:21"},
              {"kind":"PASSWORD","title":"Password","addedAt":"2026-08-20 10:00:00"}
            ]}
            """.trimIndent(),
        )

        val methods = api.methods().unwrap("способы входа")
        assertEquals(2, methods.size)
        // Привязанный вручную провайдер вправе адреса не сообщать — это не сломанный ответ.
        assertNull(methods[0].email)
        assertEquals("GITHUB", methods[0].provider)
        // Время у этого листинга через пробел, не по ISO: разбор должен пережить и такой вид.
        assertEquals("2026-08-15T21:05:21Z", methods[0].addedAt.toString())
        assertNull(methods[1].provider)
    }

    @Test
    fun `a refusal by substance still arrives with code 200`() = runTest {
        ok("""{"response":{"provider":"GITHUB","outcome":"TAKEN"}}""")

        val result = api.link(LinkProofRequest("3f2a")).unwrap("привязка")
        assertEquals("/user/auth/methods/link", capturedRequests(client).single().url.encodedPath)
        assertEquals(LinkOutcome.TAKEN, LinkOutcome.of(result.outcome))
        assertEquals(AuthProvider.GITHUB, AuthProvider.of(result.provider))
    }

    @Test
    fun `an outcome this version does not know is not a success`() {
        assertEquals(LinkOutcome.UNKNOWN, LinkOutcome.of("SOMETHING_ELSE"))
        assertEquals(false, LinkOutcome.of("SOMETHING_ELSE").success)
        assertEquals(true, LinkOutcome.of("ALREADY_YOURS").success)
    }
}
