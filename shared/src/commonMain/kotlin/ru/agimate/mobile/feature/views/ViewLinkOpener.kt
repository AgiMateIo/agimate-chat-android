package ru.agimate.mobile.feature.views

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.platform.LocalBrowserLauncher
import ru.agimate.mobile.core.platform.isSafeHttpsUrl
import ru.agimate.mobile.core.ui.theme.DarkColors
import ru.agimate.mobile.core.ui.theme.LightColors
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.views_no_browser

/**
 * Открыть ссылку из вью — через платформенный браузер и только `https`.
 *
 * Общий для лаунчера, inline-карточки и полного экрана: адрес уже проверен протоколом, схема и
 * хост перепроверяются здесь второй линией защиты — дальше последний выход из приложения наружу.
 * Цвета панели браузера берутся из светлой и тёмной темы приложения, чтобы он не выбивался из
 * оформления. `null` — ссылка открыта; строка — текст ошибки для страницы.
 */
@Composable
fun rememberViewLinkOpener(): suspend (String) -> String? {
    val browser = LocalBrowserLauncher.current
    val noBrowser = stringResource(Res.string.views_no_browser)
    return remember(browser, noBrowser) {
        { url ->
            if (!isSafeHttpsUrl(url)) {
                noBrowser
            } else {
                val opened = browser.open(
                    url = url,
                    toolbarColor = LightColors.background.toArgb(),
                    darkToolbarColor = DarkColors.background.toArgb(),
                )
                if (opened) null else noBrowser
            }
        }
    }
}
