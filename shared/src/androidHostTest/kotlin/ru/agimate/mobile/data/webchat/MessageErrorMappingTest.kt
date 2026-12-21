package ru.agimate.mobile.data.webchat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.realtime.RealtimeEvent
import ru.agimate.mobile.core.realtime.RealtimeEventParser
import ru.agimate.mobile.core.realtime.RealtimeEventType
import ru.agimate.mobile.core.realtime.WebchatMessagePayload
import ru.agimate.mobile.feature.chat.liveMessage
import kotlin.time.Instant

/**
 * Структурный дескриптор ошибки `error: { code, params }` и правило границы модели: он переносится
 * только у сообщений `stream == error` с непустым кодом. Битый конверт ошибки не должен ронять
 * разбор ни страницы истории, ни live-события — иначе одна испорченная строка прячет весь чат.
 */
class MessageErrorMappingTest {

    private fun messageDto(json: String): WebchatMessageDto =
        ApiJson.decodeFromString(WebchatMessageDto.serializer(), """{"id":"m1",$json}""")

    @Test
    fun `valid error descriptor is decoded and mapped`() {
        val dto = messageDto(
            """"stream":"error","error":{"code":"plan.quota_exceeded","params":{"window":"FIVE_HOURS"}}""",
        )

        assertEquals("plan.quota_exceeded", dto.error?.code)
        assertEquals(mapOf("window" to "FIVE_HOURS"), dto.error?.params)

        val message = ChatMessage.from(dto)
        assertEquals(MessageError("plan.quota_exceeded", mapOf("window" to "FIVE_HOURS")), message.error)
    }

    @Test
    fun `absent or null error maps to null`() {
        assertNull(messageDto(""""stream":"error"""").error)
        assertNull(messageDto(""""stream":"error","error":null""").error)

        assertNull(ChatMessage.from(messageDto(""""stream":"error"""")).error)
        assertNull(ChatMessage.from(messageDto(""""stream":"error","error":null""")).error)
    }

    @Test
    fun `empty or null code decodes to empty dto and maps to null`() {
        val nullCode = messageDto(""""stream":"error","error":{"code":null}""")
        val empty = messageDto(""""stream":"error","error":{}""")

        assertEquals("", nullCode.error?.code)
        assertEquals(emptyMap<String, String>(), nullCode.error?.params)
        assertEquals("", empty.error?.code)
        assertNull(ChatMessage.from(nullCode).error)
        assertNull(ChatMessage.from(empty).error)
    }

    @Test
    fun `params null or absent become an empty map and unknown keys survive`() {
        val absent = messageDto(""""stream":"error","error":{"code":"k"}""")
        val nullParams = messageDto(""""stream":"error","error":{"code":"k","params":null}""")
        val unknown = messageDto(""""stream":"error","error":{"code":"k","params":{"future":"x"}}""")

        assertEquals(emptyMap<String, String>(), absent.error?.params)
        assertEquals(emptyMap<String, String>(), nullParams.error?.params)
        assertEquals(mapOf("future" to "x"), unknown.error?.params)
    }

    @Test
    fun `malformed error shapes decode leniently without throwing`() {
        val shapes = listOf(
            """"error":"oops"""",
            """"error":123""",
            """"error":[]""",
            """"error":true""",
        )
        for (shape in shapes) {
            val dto = messageDto(""""stream":"error",$shape""")
            assertEquals(shape, "", dto.error?.code)
            assertEquals(shape, emptyMap<String, String>(), dto.error?.params)
            assertNull(shape, ChatMessage.from(dto).error)
        }
    }

    @Test
    fun `non-string code and non-object params decode to empty values`() {
        val numericCode = messageDto(""""stream":"error","error":{"code":123}""")
        val stringParams = messageDto(""""stream":"error","error":{"code":"k","params":"x"}""")
        val arrayParams = messageDto(""""stream":"error","error":{"code":"k","params":[]}""")

        assertEquals("", numericCode.error?.code)
        assertEquals(emptyMap<String, String>(), stringParams.error?.params)
        assertEquals(emptyMap<String, String>(), arrayParams.error?.params)
    }

    @Test
    fun `non-string params values are ignored`() {
        val dto = messageDto(
            """"stream":"error","error":{"code":"k","params":{
              "window":5,"ratio":1.5,"flag":true,"obj":{"a":1},"arr":[1],"ok":"WEEK","nil":null
            }}""",
        )

        assertEquals(mapOf("ok" to "WEEK"), dto.error?.params)
    }

    @Test
    fun `live payload decodes the same malformed shapes without throwing`() {
        val malformed = listOf(
            """{"messageId":"m1","stream":"error","error":"oops"}""",
            """{"messageId":"m1","stream":"error","error":123}""",
            """{"messageId":"m1","stream":"error","error":[]}""",
            """{"messageId":"m1","stream":"error","error":{"code":null}}""",
            """{"messageId":"m1","stream":"error","error":{"params":"x"}}""",
            """{"messageId":"m1","stream":"error","error":{"code":"k","params":{"n":5,"ok":"WEEK"}}}""",
        )
        for (json in malformed) {
            val payload = ApiJson.decodeFromString(WebchatMessagePayload.serializer(), json)
            assertNotNull(json, payload)
        }

        val mixed = ApiJson.decodeFromString(
            WebchatMessagePayload.serializer(),
            malformed.last(),
        )
        assertEquals("k", mixed.error?.code)
        assertEquals(mapOf("ok" to "WEEK"), mixed.error?.params)
    }

    @Test
    fun `realtime parser still returns a message for malformed error envelopes`() {
        val nonObject = RealtimeEventParser.parse(
            RealtimeEventType.WEBCHAT_MESSAGE,
            ApiJson.parseToJsonElement("""{"messageId":"m1","stream":"error","error":"oops"}"""),
        )
        val nonStringParams = RealtimeEventParser.parse(
            RealtimeEventType.WEBCHAT_MESSAGE,
            ApiJson.parseToJsonElement(
                """{"messageId":"m1","stream":"error","error":{"code":"k","params":{"n":5,"ok":"WEEK"}}}""",
            ),
        )

        assertNotNull(nonObject)
        assertNotNull(nonStringParams)
        val payload = (nonStringParams as RealtimeEvent.Message).payload
        assertEquals("k", payload.error?.code)
        assertEquals(mapOf("ok" to "WEEK"), payload.error?.params)
        assertTrue((nonObject as RealtimeEvent.Message).payload.error?.code.isNullOrBlank())
    }

    @Test
    fun `error is kept only on the error stream case-insensitively`() {
        for (stream in listOf("error", "ERROR", "Error")) {
            val dto = WebchatMessageDto(
                id = "m1",
                stream = stream,
                error = MessageErrorDto(code = "k", params = mapOf("p" to "v")),
            )
            assertEquals(stream, MessageError("k", mapOf("p" to "v")), ChatMessage.from(dto).error)
        }

        for (stream in listOf("answer", "progress", null)) {
            val dto = WebchatMessageDto(
                id = "m1",
                stream = stream,
                error = MessageErrorDto(code = "k"),
            )
            assertNull(stream, ChatMessage.from(dto).error)
        }
    }

    @Test
    fun `blank error code is dropped on the error stream`() {
        for (code in listOf("", " ", "\t")) {
            val dto = WebchatMessageDto(
                id = "m1",
                stream = "error",
                error = MessageErrorDto(code = code),
            )
            assertNull(dto.error?.code, ChatMessage.from(dto).error)
        }
        assertNull(
            ChatMessage.from(
                WebchatMessageDto(id = "m1", stream = "error", error = null),
            ).error,
        )
    }

    @Test
    fun `live message keeps error only on the error stream`() {
        val errorPayload = WebchatMessagePayload(
            messageId = "m1",
            stream = "error",
            error = MessageErrorDto(code = "k", params = mapOf("p" to "v")),
        )
        assertEquals(
            MessageError("k", mapOf("p" to "v")),
            liveMessage(errorPayload, now = Instant.fromEpochSeconds(0)).error,
        )

        for (stream in listOf("answer", "progress", null)) {
            val payload = WebchatMessagePayload(
                messageId = "m1",
                stream = stream,
                error = MessageErrorDto(code = "k"),
            )
            assertNull(stream, liveMessage(payload, now = Instant.fromEpochSeconds(0)).error)
        }

        assertNull(
            liveMessage(
                WebchatMessagePayload(messageId = "m1", stream = "error", error = MessageErrorDto()),
                now = Instant.fromEpochSeconds(0),
            ).error,
        )
    }

    @Test
    fun `error dto serializes as an object of the same shape`() {
        val encoded = ApiJson.encodeToString(
            MessageErrorDto.serializer(),
            MessageErrorDto(code = "k", params = mapOf("window" to "WEEK")),
        )

        assertEquals("""{"code":"k","params":{"window":"WEEK"}}""", encoded)
    }
}
