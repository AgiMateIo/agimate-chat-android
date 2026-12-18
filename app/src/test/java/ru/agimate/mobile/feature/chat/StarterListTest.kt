package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.agimate.mobile.data.agents.Starter

/** Превью подсказок: шесть карточек, остальные за «Ещё N…», раскрытие показывает все. */
class StarterListTest {

    private fun starters(count: Int): List<Starter> = (1..count).map { index ->
        Starter(text = "suggestion $index", agentSkillId = null, skillTitle = null)
    }

    @Test
    fun `up to six starters are all shown without a remainder`() {
        val items = starters(6)

        val preview = starterPreview(items, expanded = false)

        assertEquals(items, preview.shown)
        assertEquals(0, preview.rest)

        val fewer = starters(2)
        val fewerPreview = starterPreview(fewer, expanded = false)
        assertEquals(fewer, fewerPreview.shown)
        assertEquals(0, fewerPreview.rest)
    }

    @Test
    fun `eight collapsed starters show six and report two more`() {
        val items = starters(8)

        val preview = starterPreview(items, expanded = false)

        assertEquals(6, preview.shown.size)
        assertEquals(items.take(6), preview.shown)
        assertEquals(2, preview.rest)
    }

    @Test
    fun `expanded shows every starter and no remainder`() {
        val items = starters(8)

        val preview = starterPreview(items, expanded = true)

        assertEquals(items, preview.shown)
        assertEquals(0, preview.rest)
    }

    @Test
    fun `custom preview size is respected`() {
        val items = starters(5)

        val preview = starterPreview(items, expanded = false, preview = 3)

        assertEquals(items.take(3), preview.shown)
        assertEquals(2, preview.rest)
    }
}
