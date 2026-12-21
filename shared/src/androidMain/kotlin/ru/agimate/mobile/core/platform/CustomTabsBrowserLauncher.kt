package ru.agimate.mobile.core.platform

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.agimate.mobile.core.auth.CustomTabs
import ru.agimate.mobile.core.di.ApplicationContext

/**
 * Временная Android-реализация [BrowserLauncher] поверх `CustomTabs`.
 *
 * Адрес проверяется [isSafeWebUrl]: dev-сборка с подменой origin (`allowOriginOverride`) обязана
 * открывать локальные `http://10.0.2.2` и сайт dev, а остальные сборки пропускают только `https`.
 * Внешние пользовательские ссылки (`ViewLinkOpener`, `ExternalActions.openUrl`) остаются строже —
 * их проверяет [isSafeHttpsUrl].
 *
 * Контекст здесь — контекст приложения, а зовут лаунчер и из корня (`AppController` на
 * `Dispatchers.Default`). Поэтому запуск идёт на главном потоке, а `CustomTabs` добавляет
 * `FLAG_ACTIVITY_NEW_TASK` и сам превращает отказы запуска в `false`.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CustomTabsBrowserLauncher @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val config: AppConfig,
) : BrowserLauncher {
    override suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean {
        if (!isSafeWebUrl(url, allowInsecure = config.allowOriginOverride)) return false
        return withContext(Dispatchers.Main) {
            try {
                CustomTabs.open(context, Uri.parse(url), toolbarColor, darkToolbarColor)
            } catch (_: SecurityException) {
                // Целевая активность не экспортирована или запрещена политикой устройства: для
                // вызывающего это такой же отказ запуска, как отсутствие браузера.
                false
            } catch (_: RuntimeException) {
                false
            }
        }
    }
}
