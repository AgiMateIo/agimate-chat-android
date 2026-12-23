package ru.agimate.mobile.feature.contacts

import ru.agimate.mobile.data.webchat.Contact
import kotlin.test.Test
import kotlin.test.assertEquals

class ApplyAgentRenamesTest {

    @Test
    fun `rename is applied to the matching contact only`() {
        val contacts = listOf(
            contact("a1", "Старое имя", description = "описание"),
            contact("a2", "Другой агент"),
        )

        val result = applyAgentRenames(contacts, mapOf("a1" to "Новое имя"))

        assertEquals(listOf("Новое имя", "Другой агент"), result.map { it.name })
        assertEquals("описание", result[0].description)
        assertEquals("Другой агент", result[1].name)
    }

    @Test
    fun `unknown id is left untouched`() {
        val contacts = listOf(contact("a1", "Имя"))

        val result = applyAgentRenames(contacts, mapOf("missing" to "Чужое имя"))

        assertEquals(contacts, result)
    }

    @Test
    fun `empty renames keep the list as is`() {
        val contacts = listOf(contact("a1", "Первый"), contact("a2", "Второй"))

        assertEquals(contacts, applyAgentRenames(contacts, emptyMap()))
    }

    @Test
    fun `order is preserved when several contacts are renamed`() {
        val contacts = listOf(
            contact("a1", "Первый"),
            contact("a2", "Второй"),
            contact("a3", "Третий"),
        )
        val renames = mapOf("a3" to "Третий новый", "a1" to "Первый новый")

        val result = applyAgentRenames(contacts, renames)

        assertEquals(listOf("a1", "a2", "a3"), result.map { it.agentId })
        assertEquals(listOf("Первый новый", "Второй", "Третий новый"), result.map { it.name })
    }

    private fun contact(agentId: String, name: String, description: String? = null) = Contact(
        agentId = agentId,
        name = name,
        description = description,
        enabled = true,
        unreadCount = 0,
        preview = null,
        lastSessionId = null,
        lastActivityAt = null,
        isRunning = false,
    )
}
