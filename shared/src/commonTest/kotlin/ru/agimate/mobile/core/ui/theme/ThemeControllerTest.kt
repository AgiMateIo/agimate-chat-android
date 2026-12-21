package ru.agimate.mobile.core.ui.theme

import ru.agimate.mobile.testing.InMemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThemeControllerTest {

    @Test
    fun `empty store means system theme`() {
        val controller = ThemeController(InMemorySettingsStore())

        assertEquals(AppTheme.System, controller.theme.value)
    }

    @Test
    fun `choose dark persists tag and updates state`() {
        val store = InMemorySettingsStore()
        val controller = ThemeController(store)

        controller.choose(AppTheme.Dark)

        assertEquals("dark", store.getString("ui", "theme"))
        assertEquals(AppTheme.Dark, controller.theme.value)
    }

    @Test
    fun `new controller reads persisted theme`() {
        val store = InMemorySettingsStore()
        ThemeController(store).choose(AppTheme.Dark)

        assertEquals(AppTheme.Dark, ThemeController(store).theme.value)
    }

    @Test
    fun `choose light persists tag`() {
        val store = InMemorySettingsStore()
        val controller = ThemeController(store)

        controller.choose(AppTheme.Light)

        assertEquals("light", store.getString("ui", "theme"))
        assertEquals(AppTheme.Light, controller.theme.value)
    }

    @Test
    fun `choose system removes key`() {
        val store = InMemorySettingsStore()
        val controller = ThemeController(store)
        controller.choose(AppTheme.Dark)

        controller.choose(AppTheme.System)

        assertNull(store.getString("ui", "theme"))
        assertEquals(AppTheme.System, controller.theme.value)
    }

    @Test
    fun `unknown tag falls back to system`() {
        assertEquals(AppTheme.System, AppTheme.of("sepia"))
        assertEquals(AppTheme.System, AppTheme.of(null))
    }
}
