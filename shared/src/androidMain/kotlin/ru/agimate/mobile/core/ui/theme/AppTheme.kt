package ru.agimate.mobile.core.ui.theme

import android.content.Context
import android.content.res.Configuration

/**
 * Применение выбранной темы к контексту.
 *
 * В отличие от языка, здесь развилки по версии Android нет и хранит выбор приложение. Языку она
 * нужна потому, что с Android 13 язык приложения стал состоянием системы и показывается в
 * настройках телефона отдельным пунктом: своя копия рядом с ним разошлась бы. Темы приложения в
 * настройках телефона не существует ни на одной версии — расходиться не с чем, и заводить ради
 * этого две реализации незачем.
 *
 * Применяется подменой конфигурации, а не флагом в Compose: от `uiMode` зависит не только наша
 * палитра, но и выбор ресурсов `values-night` — фон окна берётся оттуда. Флаг перекрасил бы
 * содержимое, оставив окно под ним прежним.
 *
 * Чего это не чинит: подложку стартового окна. Её рисует система до запуска процесса, спросить нас
 * ей негде, и при явно выбранной теме, противоположной системной, холодный старт мигнёт. Лечится
 * только экраном запуска, и это отдельная работа.
 *
 * Объект, а не класс с внедрением: [applyTo] зовётся из `attachBaseContext`, то есть раньше, чем
 * создаётся граф и вызывается `Application.onCreate`. Хранит и выдаёт выбор `ThemeController`;
 * сюда доходит только применение уже сохранённого значения.
 */
object AppThemes {

    private const val PREFS = "ui"
    private const val KEY = "theme"

    /**
     * Хранилище здесь обычное, не device-protected, — и это безопасно ровно потому, что зовут
     * отсюда только активность. Уведомлению, которое поднимается на запертом телефоне, тема не
     * нужна: его рисует система в своей.
     */
    fun applyTo(base: Context): Context {
        val stored = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val night = when (AppTheme.of(stored)) {
            AppTheme.System -> return base
            AppTheme.Light -> Configuration.UI_MODE_NIGHT_NO
            AppTheme.Dark -> Configuration.UI_MODE_NIGHT_YES
        }
        val config = Configuration(base.resources.configuration)
        // Тип устройства (телефон, часы, автомобиль) живёт в тех же битах — его надо сохранить.
        config.uiMode = night or (config.uiMode and Configuration.UI_MODE_TYPE_MASK)
        return base.createConfigurationContext(config)
    }
}
