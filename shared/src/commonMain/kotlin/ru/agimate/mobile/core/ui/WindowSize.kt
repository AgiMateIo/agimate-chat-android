package ru.agimate.mobile.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities

/**
 * Размер окна приложения в dp.
 *
 * Замена Android-only `LocalConfiguration.current.screenWidthDp/screenHeightDp`: ширина нужна,
 * чтобы отличить планшет от телефона и сузить пузыри, высота — чтобы ограничить высоту
 * inline-вью долей экрана. Окно отдаёт размер в пикселях, поэтому переводим его через плотность
 * текущей композиции.
 */
@Composable
fun windowSizeDp(): DpSize {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) { DpSize(size.width.toDp(), size.height.toDp()) }
}

/** Ширина, с которой двухпанельная раскладка показывает две колонки: список агентов и диалог. */
const val TWO_PANE_MIN_WIDTH_DP = 840

internal fun twoPaneLayoutAllowed(twoPane: Boolean, widthDp: Float): Boolean =
    twoPane && widthDp >= TWO_PANE_MIN_WIDTH_DP

/** Пока сообщение в полёте, раскладка не меняется: уничтожение ViewModel отменило бы отправку. */
internal fun resolveWideLayout(current: Boolean, target: Boolean, canNavigateAway: Boolean): Boolean =
    if (canNavigateAway) target else current

@Composable
fun isTwoPaneLayout(): Boolean =
    twoPaneLayoutAllowed(LocalPlatformCapabilities.current.twoPane, windowSizeDp().width.value)
