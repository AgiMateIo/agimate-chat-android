package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Условие «лента у низа» для перевёрнутого списка: оно опирается на ключ удерживаемой строки, а
 * не только на индекс, потому что lazy-список сохраняет прежнюю первую видимую строку по ключу.
 */
class ChatAutoScrollTest {

    private val slop = 120

    private fun nearBottom(
        index: Int,
        offset: Int,
        key: Any?,
        previousNewestKey: Any?,
    ): Boolean = isNearListBottom(
        firstVisibleItemIndex = index,
        firstVisibleItemScrollOffset = offset,
        firstVisibleItemKey = key,
        previousNewestKey = previousNewestKey,
        bottomSlopPx = slop,
    )

    @Test
    fun `bottom item sticks`() {
        assertTrue(nearBottom(index = 0, offset = 0, key = "m:new", previousNewestKey = "m:new"))
        assertTrue(nearBottom(index = 0, offset = slop, key = "m:new", previousNewestKey = "m:new"))
        // Первая раскладка: ключей ещё нет, но список стоит на нуле.
        assertTrue(nearBottom(index = 0, offset = 0, key = null, previousNewestKey = null))
    }

    @Test
    fun `anchored after a single prepend sticks`() {
        // Прежняя новейшая строка переехала на index 1, но удержана по ключу.
        assertTrue(nearBottom(index = 1, offset = 0, key = "m:new", previousNewestKey = "m:new"))
        assertTrue(nearBottom(index = 1, offset = slop, key = "m:new", previousNewestKey = "m:new"))
    }

    @Test
    fun `anchored after a multi-row prepend sticks`() {
        // Новый день: сообщение + разделитель дня сдвигают прежнюю новейшую строку на index 2.
        assertTrue(nearBottom(index = 2, offset = 0, key = "m:prev", previousNewestKey = "m:prev"))
        // Группа прогресса с карточками: k карточек + строка группы дают сдвиг >= 3.
        assertTrue(nearBottom(index = 3, offset = slop / 2, key = "m:prev", previousNewestKey = "m:prev"))
        assertTrue(nearBottom(index = 5, offset = 0, key = "m:prev", previousNewestKey = "m:prev"))
    }

    @Test
    fun `beyond slop does not stick`() {
        assertFalse(nearBottom(index = 0, offset = slop + 1, key = "m:new", previousNewestKey = "m:new"))
        assertFalse(nearBottom(index = 1, offset = slop + 1, key = "m:new", previousNewestKey = "m:new"))
    }

    @Test
    fun `scrolled-up one row does not stick`() {
        // Индекс 1 и offset 0, но это более старая строка: пользователь отмотал на длинный ответ.
        assertFalse(nearBottom(index = 1, offset = 0, key = "m:older", previousNewestKey = "m:new"))
        assertFalse(nearBottom(index = 1, offset = 60, key = "m:older", previousNewestKey = "m:new"))
    }

    @Test
    fun `scrolled-up several rows does not stick`() {
        assertFalse(nearBottom(index = 3, offset = 0, key = "m:older", previousNewestKey = "m:new"))
        assertFalse(nearBottom(index = 5, offset = 0, key = "m:older", previousNewestKey = "m:new"))
    }

    @Test
    fun `anchored index without a previous newest key does not stick`() {
        assertFalse(nearBottom(index = 1, offset = 0, key = "m:new", previousNewestKey = null))
    }

    @Test
    fun `typing item cases`() {
        // «Печатает…» стоит на index 0 — это низ.
        assertTrue(nearBottom(index = 0, offset = 0, key = "typing", previousNewestKey = "m:new"))
        // Появление «печатает…» сдвигает прежнюю новейшую строку на index 1, удержание по ключу остаётся.
        assertTrue(nearBottom(index = 1, offset = 0, key = "m:new", previousNewestKey = "m:new"))
        // А отмотанная вверх история под «печатает…» — уже не низ.
        assertFalse(nearBottom(index = 1, offset = 0, key = "m:older", previousNewestKey = "m:new"))
    }
}
