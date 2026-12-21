package ru.agimate.mobile.data.webchat

import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlin.time.Instant

class ChatMessageKeyTest {

    private fun message(
        rowId: String? = null,
        messageId: String? = null,
        localId: String? = null,
    ) = ChatMessage(
        rowId = rowId,
        messageId = messageId,
        direction = MessageDirection.AGENT,
        stream = MessageStream.ANSWER,
        text = "текст",
        attachments = emptyList(),
        createdAt = Instant.parse("2026-08-15T10:00:00Z"),
        localId = localId,
    )

    @Test
    fun `identifiers are preferred in order`() {
        assertEquals("row", message(rowId = "row", messageId = "m", localId = "local").key)
        assertEquals("local", message(messageId = "m", localId = "local").key)
        assertEquals("m", message(messageId = "m").key)
    }

    /** Все три идентификатора необязательны, а два одинаковых ключа роняют LazyColumn. */
    @Test
    fun `a message without any identifier still gets a unique key`() {
        val first = message()
        val second = message()

        assertTrue(first.key.isNotBlank(), "ключ не должен быть пустым")
        assertNotEquals(first.key, second.key, "два безымянных сообщения — разные элементы списка")
    }

    /**
     * Правка сообщения не должна выглядеть для списка сменой элемента: ответ на отправку приносит
     * `messageId` уже после того, как пузырь нарисован.
     */
    @Test
    fun `copy keeps the key the message was created with`() {
        val optimistic = message(localId = "local-1")

        val confirmed = optimistic.copy(messageId = "m-42", pending = false)

        assertEquals("local-1", confirmed.key)
    }
}
