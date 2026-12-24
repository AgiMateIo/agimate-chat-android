package ru.agimate.mobile.core.views

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.unit.dp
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
 * Компоненты interop (SwingPanel) в Compose Desktop лежат выше Compose-полотна. Compose 1.13
 * вычисляет `clipBounds` по ближайшим обрезающим предкам (вьюпорт `LazyColumn`, рамка карточки) и
 * сжимает AWT-группу, но heavyweight JOGL-канвас CEF фактически рисует свои полные необрезанные
 * границы — живая проверка на macOS показала, что при прокрутке карточки канвас закрывает шапку и
 * перехватывает клики. Оверлеи, попапы и меню Compose рисует на том же полотне под interop-слоем,
 * поэтому тоже оказались бы под канвасом. При [LocalViewSurfaceHidden] поверхность скрывается:
 * `SwingPanel` получает нулевой размер, и `SwingInteropViewHolder` сам снимает AWT-группу с
 * экрана и из hit-testing (`group.isVisible = false` при пустых границах), а `Box` занимает то же
 * место (фон рисует модификатор вызывающего, обычно `.background(background)`). Скрытие сжимает
 * живой вьюпорт страницы до 0×0 (reflow страницы — осознанная цена механизма), поэтому отчёты
 * `size-changed` во время скрытия отбрасываются, а последняя высота карточки сохраняется.
 *
 * Страницу нельзя запускать, пока поверхность ни разу не была показана: загрузка в 0×0 и
 * последующее разворачивание оставляют канвас чёрным (проверено живьём: GLCanvas не
 * перерисовывается). Поэтому `PlatformViewHost.desktop` не создаёт сеанс при скрытом состоянии
 * на входе, `DesktopSandboxBrowser.start` откладывает загрузку URL до `onAfterCreated` и первого
 * показа ([DesktopSandboxBrowser.notifySurfaceShown], который зовёт эта поверхность), а до
 * первого показа `SwingPanel` не монтируется нулевым — в том числе если поверхность скрыли
 * между созданием сеанса и `ready`. Уже показанная поверхность корректно переживает
 * скрытие/показ через нулевой размер.
 *
 * Перемонтировать `SwingPanel` нельзя: при уходе из композиции AWT-компонент остаётся привязан к
 * старой группе, и новый `SwingPanel` не смог бы добавить его к себе. Показ через нулевой размер
 * сохраняет тот же holder, сеанс CEF, страницу и ввод; после возврата размера канвас снова
 * получает фокус и события. Механизм опирается на внутреннее поведение Compose 1.13
 * (`SwingInteropViewHolder` скрывает группу при пустых границах) — при обновлении Compose нужен
 * smoke-тест скрытия/показа (см. чек-лист ревью в `docs/kmp-architecture.md`).
 *
 * До [DesktopSandboxBrowser.ready] канвас не монтируется: первый `paint` до завершения
 * `onAfterCreated` в JCEF 152 запускает второе создание нативного браузера (см. KDoc `ready`).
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
    val hidden = LocalViewSurfaceHidden.current
    // Если поверхность стала скрытой до готовности браузера (первая инициализация CEF занимает
    // секунды), не монтируем SwingPanel нулевым до первого показа: Show не случался, а загрузка
    // отложена в DesktopSandboxBrowser.start до notifySurfaceShown(), поэтому 0×0 не возникнет.
    var shownOnce by remember { mutableStateOf(!hidden) }
    if (!hidden) {
        SideEffect {
            shownOnce = true
            browser.notifySurfaceShown()
        }
    }
    if (!shownOnce) {
        Box(modifier)
        return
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
    Box(modifier) {
        SwingPanel(
            modifier = if (hidden) Modifier.size(0.dp) else Modifier.fillMaxSize(),
            factory = { component.also { it.isVisible = true } },
            update = { it.isVisible = true },
        )
    }
}
