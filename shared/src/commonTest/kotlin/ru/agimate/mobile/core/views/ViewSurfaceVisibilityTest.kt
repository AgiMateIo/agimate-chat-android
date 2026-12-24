package ru.agimate.mobile.core.views

import androidx.compose.animation.EnterExitState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Полная видимость элемента списка: heavyweight-поверхность можно показывать только целиком
 * внутри вьюпорта, и границы включительно, иначе канвас окажется под шапкой, панелью ввода или
 * оверлеем.
 */
class ViewSurfaceVisibilityTest {

    @Test
    fun `item inside viewport is fully visible`() {
        assertTrue(isItemFullyVisible(itemOffset = 100, itemSize = 300, viewportStartOffset = 0, viewportEndOffset = 500))
    }

    @Test
    fun `exact viewport boundaries count as fully visible`() {
        assertTrue(isItemFullyVisible(itemOffset = 0, itemSize = 500, viewportStartOffset = 0, viewportEndOffset = 500))
        assertTrue(isItemFullyVisible(itemOffset = 50, itemSize = 100, viewportStartOffset = 50, viewportEndOffset = 150))
    }

    @Test
    fun `item partially clipped at top is not fully visible`() {
        assertFalse(isItemFullyVisible(itemOffset = -1, itemSize = 300, viewportStartOffset = 0, viewportEndOffset = 500))
        assertFalse(isItemFullyVisible(itemOffset = 49, itemSize = 100, viewportStartOffset = 50, viewportEndOffset = 150))
    }

    @Test
    fun `item partially clipped at bottom is not fully visible`() {
        assertFalse(isItemFullyVisible(itemOffset = 100, itemSize = 401, viewportStartOffset = 0, viewportEndOffset = 500))
        assertFalse(isItemFullyVisible(itemOffset = 51, itemSize = 100, viewportStartOffset = 50, viewportEndOffset = 150))
    }

    @Test
    fun `item outside viewport is not fully visible`() {
        assertFalse(isItemFullyVisible(itemOffset = 600, itemSize = 100, viewportStartOffset = 0, viewportEndOffset = 500))
        assertFalse(isItemFullyVisible(itemOffset = -200, itemSize = 100, viewportStartOffset = 0, viewportEndOffset = 500))
    }

    @Test
    fun `zero size item at viewport start counts as visible and outside as hidden`() {
        assertTrue(isItemFullyVisible(itemOffset = 0, itemSize = 0, viewportStartOffset = 0, viewportEndOffset = 500))
        assertFalse(isItemFullyVisible(itemOffset = -1, itemSize = 0, viewportStartOffset = 0, viewportEndOffset = 500))
        assertFalse(isItemFullyVisible(itemOffset = 501, itemSize = 0, viewportStartOffset = 0, viewportEndOffset = 500))
    }

    @Test
    fun `negative viewport start from content padding keeps items in padding visible`() {
        // LazyListLayoutInfo отдаёт viewportStartOffset = -beforeContentPadding: область
        // contentPadding ещё видна, поэтому элемент в ней считается полностью видимым.
        assertTrue(isItemFullyVisible(itemOffset = -12, itemSize = 100, viewportStartOffset = -12, viewportEndOffset = 512))
        assertFalse(isItemFullyVisible(itemOffset = -13, itemSize = 100, viewportStartOffset = -12, viewportEndOffset = 512))
    }

    @Test
    fun `item as tall as the viewport is fully visible once scrolled into it`() {
        // Вьюпорт ленты H=572 с contentPadding 12 dp: смещения -12..560, размах 572.
        // Карточка, ограниченная высотой вьюпорта, помещается целиком; более высокая — нет.
        assertTrue(isItemFullyVisible(itemOffset = -12, itemSize = 572, viewportStartOffset = -12, viewportEndOffset = 560))
        assertFalse(isItemFullyVisible(itemOffset = -12, itemSize = 573, viewportStartOffset = -12, viewportEndOffset = 560))
        // С учётом padding карточка уже́ вьюпорта и полностью видна даже у нижней привязки (offset 0).
        assertTrue(isItemFullyVisible(itemOffset = 0, itemSize = 548, viewportStartOffset = -12, viewportEndOffset = 560))
    }

    @Test
    fun `navigation transition hides surfaces only when screen is exiting`() {
        assertTrue(isNavigationTransitionExiting(EnterExitState.PostExit))
        assertFalse(isNavigationTransitionExiting(EnterExitState.Visible))
        assertFalse(isNavigationTransitionExiting(EnterExitState.PreEnter))
    }

    @Test
    fun `overlay tracker counts open overlays and ignores extra close`() {
        val tracker = ViewSurfaceOverlayTracker()
        assertFalse(tracker.anyOpen)
        tracker.open()
        assertTrue(tracker.anyOpen)
        tracker.open()
        tracker.close()
        assertTrue(tracker.anyOpen, "второе меню ещё открыто")
        tracker.close()
        assertFalse(tracker.anyOpen)
        tracker.close()
        assertEquals(false, tracker.anyOpen, "лишний close не уводит счётчик в минус")
        tracker.open()
        assertTrue(tracker.anyOpen)
    }
}
