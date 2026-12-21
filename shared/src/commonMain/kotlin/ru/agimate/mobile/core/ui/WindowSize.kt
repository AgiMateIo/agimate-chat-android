package ru.agimate.mobile.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize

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
