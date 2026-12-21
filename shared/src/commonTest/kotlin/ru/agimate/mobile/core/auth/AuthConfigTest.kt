package ru.agimate.mobile.core.auth

import kotlin.test.Test
import kotlin.test.assertEquals

/** Фиксирует решение dev/prod-флага: адрес возврата выбирается из AppConfig.useAppLink. */
class AuthConfigTest {

    @Test
    fun `App Link выбирается, когда флаг включён`() {
        assertEquals(AuthConfig.appLinkRedirect, AuthConfig.redirectUri(useAppLink = true))
    }

    @Test
    fun `схема остаётся запасной, когда флаг выключен`() {
        assertEquals(AuthConfig.schemeRedirect, AuthConfig.redirectUri(useAppLink = false))
    }
}
