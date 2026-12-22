package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * Видимость desktop-окна: `desktopApp/Main.kt` обновляет [visible] по событиям фокуса окна
 * (`windowLostFocus`/`windowGainedFocus`). Пушей на desktop нет, но контракт остаётся честным:
 * общий код видит, когда окно потеряло фокус, и не полагается на всегда-true заглушку.
 *
 * `@Volatile` нужен, потому что пишет слушатель AWT-событий на EDT, а читает общий код из
 * корутин на других потоках.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopAppVisibility @Inject constructor() : AppVisibility {
    @Volatile
    override var visible: Boolean = true
}
