package ru.agimate.mobile.core.views

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import ru.agimate.mobile.core.platform.CachedFile

/**
 * Заглушка: CEF-документ предпросмотра подключается отдельным шагом; пока
 * `PlatformCapabilities.Desktop.htmlPreview = false`, предпросмотр недостижим.
 */
@Composable
actual fun PlatformHtmlPreview(
    file: CachedFile,
    background: Color,
    modifier: Modifier,
    onFailed: () -> Unit,
) {
    Box(modifier)
}
