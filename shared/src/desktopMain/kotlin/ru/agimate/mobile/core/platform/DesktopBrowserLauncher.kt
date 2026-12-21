package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.awt.Desktop
import java.net.URI

/**
 * Временная desktop-реализация фазы 4: [BrowserLauncher] через `java.awt.Desktop`.
 *
 * Адрес проверяется [isSafeWebUrl]: dev-сборка с подменой origin (`allowOriginOverride`) открывает
 * локальные `http://`, остальные пропускают только `https`. OAuth loopback на desktop появится
 * в фазе 5; до тех пор `false` — браузер не открылся или адрес отклонён.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopBrowserLauncher @Inject constructor(
    private val config: AppConfig,
) : BrowserLauncher {
    override suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean {
        if (!isSafeWebUrl(url, allowInsecure = config.allowOriginOverride)) return false
        return runCatching {
            Desktop.getDesktop().browse(URI(url))
        }.isSuccess
    }
}
