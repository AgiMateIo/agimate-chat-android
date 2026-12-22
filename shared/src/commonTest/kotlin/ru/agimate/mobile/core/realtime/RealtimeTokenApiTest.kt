package ru.agimate.mobile.core.realtime

import io.ktor.http.HttpMethod
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient

class RealtimeTokenApiTest {

    @Test
    fun `user channel token posts to centrifugo token endpoint`() = runTest {
        val client = mockClient({
            jsonResponse(
                """{"response":{"connectionToken":"c","subscriptionToken":"s","channel":"user:1","wsUrl":"ws://x/connection/websocket"}}"""
            )
        })
        val api = RealtimeTokenApi(client)
        val token = api.userChannelToken()
        val request = capturedRequests(client).single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("/control/manage/centrifugo/token", request.url.encodedPath)
        assertEquals("c", token.connectionToken)
        assertEquals("s", token.subscriptionToken)
        assertEquals("user:1", token.channel)
        assertEquals("ws://x/connection/websocket", token.wsUrl)
    }
}
