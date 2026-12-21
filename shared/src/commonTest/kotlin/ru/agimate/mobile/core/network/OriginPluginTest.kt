package ru.agimate.mobile.core.network

import io.ktor.client.request.get
import io.ktor.http.URLProtocol
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.testing.InMemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals

class OriginPluginTest {

    private fun provider(
        settings: InMemorySettingsStore = InMemorySettingsStore(),
        allowOriginOverride: Boolean = true,
        apiOrigin: String = "https://api.agimate.io",
    ) = OriginProvider(
        settings,
        AppConfig(
            debug = true,
            apiOrigin = apiOrigin,
            siteOrigin = "https://agimate.io",
            allowOriginOverride = allowOriginOverride,
            useAppLink = false,
            rustoreProjectId = "",
            appVersionName = "test",
        ),
    )

    @Test
    fun `the placeholder is rewritten to the overridden origin keeping path and query`() = runTest {
        val origins = provider().apply { override("10.0.2.2:8000") }
        val client = mockClient(
            handler = { jsonResponse("{}") },
            originPlugin(origins),
        )

        client.get("${PLACEHOLDER_BASE_URL}control/manage/files/?page=2&size=30")

        val url = capturedRequests(client).single().url
        assertEquals(URLProtocol.HTTP, url.protocol)
        assertEquals("10.0.2.2", url.host)
        assertEquals(8000, url.port)
        assertEquals("/control/manage/files/", url.encodedPath)
        assertEquals("page=2&size=30", url.encodedQuery)
    }

    @Test
    fun `without an override the placeholder origin stays as configured`() = runTest {
        val origins = provider(
            allowOriginOverride = false,
            apiOrigin = PLACEHOLDER_BASE_URL.trimEnd('/'),
        )
        val client = mockClient(
            handler = { jsonResponse("{}") },
            originPlugin(origins),
        )

        client.get("${PLACEHOLDER_BASE_URL}user/me")

        val url = capturedRequests(client).single().url
        assertEquals("origin.invalid", url.host)
        assertEquals("/user/me", url.encodedPath)
    }

    @Test
    fun `every retry goes through the origin rewrite`() = runTest {
        val origins = provider().apply { override("https://stand.example:9443") }
        var calls = 0
        val client = mockClient(
            handler = {
                calls++
                if (calls == 1) status(502) else jsonResponse("{}")
            },
            retryPlugin(delaysMillis = listOf(0, 0)),
            originPlugin(origins),
        )

        client.get("${PLACEHOLDER_BASE_URL}listing?x=1")

        val urls = capturedRequests(client).map { it.url }
        assertEquals(2, urls.size)
        urls.forEach { url ->
            assertEquals(URLProtocol.HTTPS, url.protocol)
            assertEquals("stand.example", url.host)
            assertEquals(9443, url.port)
            assertEquals("/listing", url.encodedPath)
            assertEquals("x=1", url.encodedQuery)
        }
    }
}
