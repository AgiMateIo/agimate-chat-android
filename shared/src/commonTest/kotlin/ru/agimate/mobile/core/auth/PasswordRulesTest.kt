package ru.agimate.mobile.core.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Граница в байтах — единственное, ради чего эта проверка существует отдельно от сервера: по
 * символам такой пароль выглядит коротким, и форма, считающая символы, пропустила бы отказ.
 */
class PasswordRulesTest {

    @Test
    fun `eight characters are enough`() {
        assertNull(PasswordRules.problem("12345678"))
    }

    @Test
    fun `seven are not`() {
        val problem = PasswordRules.problem("1234567")
        assertNotNull(problem)
        assertIs<UiText.Res>(problem)
        assertEquals(uiText(Res.string.password_too_short, PasswordRules.MIN_LENGTH), problem)
    }

    @Test
    fun `cyrillic runs out of bytes before it runs out of characters`() {
        // 40 букв по два байта — 80 при потолке в 72, а по символам пароль ещё короткий.
        val password = "п".repeat(40)
        val problem = PasswordRules.problem(password)
        assertNotNull(problem)
        assertEquals(uiText(Res.string.password_too_long), problem)
        assertNull(PasswordRules.problem("п".repeat(36)))
    }

    @Test
    fun `emoji count as their bytes too`() {
        assertNotNull(PasswordRules.problem("🙂".repeat(19)))
    }
}
