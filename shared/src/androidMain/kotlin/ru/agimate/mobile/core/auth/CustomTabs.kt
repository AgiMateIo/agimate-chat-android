package ru.agimate.mobile.core.auth

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent

/**
 * Вход открывается **только** в Custom Tabs. Встроенный WebView использовать нельзя: Google
 * отклоняет в нём OAuth (`disallowed_useragent`), то есть путь ломается на первом же провайдере
 * из четырёх.
 */
object CustomTabs {

    fun open(context: Context, uri: Uri, toolbarColor: Int, darkToolbarColor: Int): Boolean = try {
        val customTabs = CustomTabsIntent.Builder()
            .setShowTitle(false)
            .setUrlBarHidingEnabled(true)
            .setDefaultColorSchemeParams(
                CustomTabColorSchemeParams.Builder().setToolbarColor(toolbarColor).build()
            )
            .setColorSchemeParams(
                CustomTabsIntent.COLOR_SCHEME_DARK,
                CustomTabColorSchemeParams.Builder().setToolbarColor(darkToolbarColor).build(),
            )
            .build()
        // Запуск идёт и из Application-контекста (AppController держит граф, а не Activity):
        // без NEW_TASK startActivity с такого контекста падает AndroidRuntimeException.
        customTabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        customTabs.launchUrl(context, uri)
        true
    } catch (_: ActivityNotFoundException) {
        // Браузера на устройстве нет вообще — редкий, но возможный случай на кастомных прошивках.
        false
    } catch (_: SecurityException) {
        // Целевая активность не экспортирована или запрещена политикой устройства.
        false
    } catch (_: RuntimeException) {
        // В том числе AndroidRuntimeException, если контекст всё же не подошёл для старта:
        // для вызывающего это такой же отказ запуска, как отсутствие браузера.
        false
    }
}
