package ru.agimate.mobile.core.views

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import ru.agimate.mobile.core.platform.CachedFile

/**
 * Платформенный показ HTML-файла из кэша в песочнице приложения.
 *
 * Отдельная точка входа, а не [PlatformViewHost]: у предпросмотра нет обёртки, моста и вызова
 * инструментов, только один документ. На desktop это CEF-документ с отключённой сетью; на
 * Android и iOS — пустой `Box`, потому что там файл открывает система и `htmlPreview` выключен.
 *
 * [onFailed] вызывается, когда движок или документ не поднялись: экран показывает ошибку с
 * повтором, а не пустой экран.
 */
@Composable
expect fun PlatformHtmlPreview(
    file: CachedFile,
    background: Color,
    modifier: Modifier = Modifier,
    onFailed: () -> Unit = {},
)
