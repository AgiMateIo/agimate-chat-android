package ru.agimate.mobile.core.views

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
 */
@Composable
internal fun DesktopCefSurface(
    browser: DesktopSandboxBrowser,
    modifier: Modifier = Modifier,
) {
    val component = browser.component
    val hidden = LocalViewSurfaceHidden.current
    DisposableEffect(component, hidden) {
        val wasVisible = component.isVisible
        component.isVisible = !hidden
        onDispose { component.isVisible = wasVisible }
    }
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
        factory = { component },
    )
}
