package ru.agimate.mobile.core.views

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

/**
 * Compose-поверхность OSR-браузера песочницы: `SwingPanel` вокруг heavyweight JOGL `GLCanvas` из
 * [DesktopSandboxBrowser.component].
 *
 * Браузер не пересоздаётся при рекомпозиции: им владеет вызывающий сеанс и передаёт сюда уже
 * созданный экземпляр, а [SwingPanel] лишь размещает его AWT-компонент. Клик по канвасу возвращает
 * ему фокус, чтобы клавиатура и колесо доходили до страницы.
 *
 * Heavyweight-канвас рисуется поверх Compose и не обрезается вьюпортом `LazyColumn`, поэтому
 * поверх него нельзя полагаться на clip/оверлей Compose, а `compose.interop.blending` с JOGL даёт
 * чёрные артефакты (см. результаты спайка). Раскладку задаёт экран, а на время Compose-оверлея
 * канвас скрывается через [LocalViewSurfaceHidden].
 *
 * До [DesktopSandboxBrowser.ready] канвас не монтируется: первый `paint` до завершения
 * `onAfterCreated` в JCEF 152 запускает второе создание нативного браузера (см. KDoc `ready`).
 * Видимость выставляется до добавления канваса в иерархию (`factory`) и при обновлениях
 * (`update`), поэтому при уже открытом оверлее [LocalViewSurfaceHidden] канвас не мигнёт.
 */
@Composable
internal fun DesktopCefSurface(
    browser: DesktopSandboxBrowser,
    modifier: Modifier = Modifier,
) {
    val ready by browser.ready.collectAsState()
    if (!ready) {
        Box(modifier)
        return
    }
    val component = browser.component
    val visible = !LocalViewSurfaceHidden.current
    DisposableEffect(component) {
        val focusOnClick = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                component.requestFocusInWindow()
            }
        }
        component.addMouseListener(focusOnClick)
        onDispose { component.removeMouseListener(focusOnClick) }
    }
    SwingPanel(
        modifier = modifier,
        factory = {
            component.also { it.isVisible = visible }
        },
        update = { it.isVisible = visible },
    )
}
