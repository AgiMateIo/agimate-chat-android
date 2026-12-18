package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Адрес страницы тарифов: язык приложения нормализуется до `ru`/`en`, а `from` помечает источник.
 */
class PlansLinkTest {

    @Test
    fun `language code keeps only known russian and falls back to english`() {
        assertEquals("ru", plansLanguageCode("ru"))
        assertEquals("ru", plansLanguageCode("ru-RU"))
        assertEquals("en", plansLanguageCode("EN"))
        assertEquals("en", plansLanguageCode("de"))
        assertEquals("en", plansLanguageCode(null))
        assertEquals("en", plansLanguageCode(""))
        assertEquals("en", plansLanguageCode("   "))
    }

    @Test
    fun `plans url trims trailing slash and normalizes language`() {
        assertEquals(
            "https://www.agimate.io/ru/plans?from=chat_quota",
            plansUrl("https://www.agimate.io/", "ru"),
        )
        assertEquals(
            "http://10.0.2.2:3000/en/plans?from=chat_quota",
            plansUrl("http://10.0.2.2:3000", "EN"),
        )
        assertEquals(
            "http://10.0.2.2:3000/en/plans?from=chat_quota",
            plansUrl("http://10.0.2.2:3000", "de"),
        )
    }

    @Test
    fun `plans source marker is chat_quota`() {
        assertEquals("chat_quota", PLANS_FROM)
    }
}
