package ru.agimate.mobile.core.views

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Полностью ли элемент списка помещается во вьюпорт.
 *
 * Сравнение по границам, а не по пересечению: частично видимый heavyweight-канвас нельзя
 * показывать под шапкой, панелью ввода или оверлеем — он рисуется поверх Compose и перехватывает
 * клики. Смещения — в координатах `LazyListLayoutInfo`: `viewportStartOffset`/`viewportEndOffset`
 * уже учитывают `contentPadding` и перевёрнутый список, поэтому функция применима и к чату.
 */
internal fun isItemFullyVisible(
    itemOffset: Int,
    itemSize: Int,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
): Boolean = itemOffset >= viewportStartOffset && itemOffset + itemSize <= viewportEndOffset

/**
 * Экран навигации уходит из кадра на fade-переходе.
 *
 * Пока `AnimatedContent`-переход уходит (`targetState == PostExit`), экран остаётся в
 * композиции и получает `alpha` через `graphicsLayer`, но heavyweight interop-слой Compose этот
 * alpha игнорирует и рисуется поверх нового экрана, перехватывая клики. Поэтому поверхности вью
 * скрываются у уходящего экрана; входящий экран — законная цель перехода и грузится сразу.
 */
internal fun isNavigationTransitionExiting(targetState: EnterExitState): Boolean =
    targetState == EnterExitState.PostExit

/**
 * Скрывает heavyweight-поверхности вью, пока экран-владелец уходит с fade-перехода навигации.
 * Используется контентом маршрута, который живёт в `AnimatedContent` (`NavHost`), чтобы уходящий
 * экран (например, Chat → Contacts с fade) не оставил канвас CEF поверх нового экрана.
 */
@Composable
internal fun AnimatedContentScope.viewSurfaceHiddenByTransition(): Boolean =
    isNavigationTransitionExiting(transition.targetState)

/**
 * Счётчик внутриоконных Compose-оверлеев поверх экрана с heavyweight-вью.
 *
 * Меню и попапы Compose Desktop по умолчанию рисуются на том же полотне, что и экран, а значит,
 * оказываются под AWT-канвасом CEF и не получают клики. Меню сообщает об открытии через
 * [TrackViewSurfaceOverlay], экран-владелец читает [anyOpen] и скрывает поверхности через
 * [LocalViewSurfaceHidden]. Счётчик, а не флаг: несколько меню могут быть открыты одновременно.
 */
@Stable
internal class ViewSurfaceOverlayTracker {
    private var openOverlays by mutableIntStateOf(0)

    /** Открыт хотя бы один учтённый оверлей. */
    internal val anyOpen: Boolean get() = openOverlays > 0

    internal fun open() {
        openOverlays++
    }

    internal fun close() {
        if (openOverlays > 0) openOverlays--
    }
}

/**
 * Трекер оверлеев текущего экрана; `null` — экран не предоставил трекер, меню ничего не сообщает.
 * Провайдер ставит экран-владелец (чат), а меню-потомки пользуются [TrackViewSurfaceOverlay].
 */
internal val LocalViewSurfaceOverlayTracker =
    staticCompositionLocalOf<ViewSurfaceOverlayTracker?> { null }

/**
 * Сообщает ближайшему [LocalViewSurfaceOverlayTracker], что меню открыто.
 *
 * Действует, пока [open] истинно; повторный вызов с тем же значением ничего не меняет, закрытие
 * меню или уход композиции гарантированно уменьшают счётчик.
 */
@Composable
internal fun TrackViewSurfaceOverlay(open: Boolean) {
    val tracker = LocalViewSurfaceOverlayTracker.current ?: return
    DisposableEffect(tracker, open) {
        if (open) tracker.open()
        onDispose {
            if (open) tracker.close()
        }
    }
}
