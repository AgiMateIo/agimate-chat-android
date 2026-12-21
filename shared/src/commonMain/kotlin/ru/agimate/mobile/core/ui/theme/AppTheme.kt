package ru.agimate.mobile.core.ui.theme

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.compose.resources.StringResource
import ru.agimate.mobile.core.platform.SettingsStore
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Тема интерфейса.
 *
 * Состояний ровно три, как на вебе: без явного выбора приложение следует телефону, явный выбор
 * телефон перебивает. «Как в системе» — это отсутствие выбора, а не третье его значение.
 */
enum class AppTheme(
    /** `null` — «как в системе»: своего выбора нет, решает телефон. */
    val tag: String?,
    val titleRes: StringResource,
) {
    System(null, Res.string.theme_system),
    Light("light", Res.string.theme_light),
    Dark("dark", Res.string.theme_dark);

    companion object {
        fun of(tag: String?): AppTheme = entries.firstOrNull { it.tag != null && it.tag == tag } ?: System
    }
}

/** Нужно ли рисовать тёмную палитру: явный выбор перебивает системную настройку. */
fun AppTheme.isDark(systemDark: Boolean): Boolean = when (this) {
    AppTheme.System -> systemDark
    AppTheme.Light -> false
    AppTheme.Dark -> true
}

/**
 * Хранение выбранной темы и её состояние на время жизни процесса.
 *
 * В отличие от языка, здесь развилки по версии Android нет и хранит выбор приложение. Языку она
 * нужна потому, что с Android 13 язык приложения стал состоянием системы и показывается в
 * настройках телефона отдельным пунктом: своя копия рядом с ним разошлась бы. Темы приложения в
 * настройках телефона не существует ни на одной версии — расходиться не с чем, и заводить ради
 * этого две реализации незачем.
 *
 * Имена файла и ключа — часть формата хранения: прежний Android-код писал их в SharedPreferences,
 * и после обновления выбор должен читаться оттуда же. «Как в системе» — отсутствие ключа, а не
 * третье значение: так же устроено и веб-приложение.
 *
 * Применяется тема подменой конфигурации, а не флагом в Compose: от `uiMode` зависит не только
 * наша палитра, но и выбор ресурсов `values-night` — фон окна берётся оттуда. Подмену делает
 * Android-реализация `AppThemes.applyTo` в `attachBaseContext`; контроллер только хранит выбор и
 * сообщает его композиции, а пересоздание активности просит экран через `LocalAppRecreate`.
 */
@SingleIn(AppScope::class)
class ThemeController @Inject constructor(
    private val settings: SettingsStore,
) {
    private val _theme = MutableStateFlow(AppTheme.of(settings.getString(PREFS, KEY)))

    /** Текущая тема; источник истины на время жизни процесса. */
    val theme: StateFlow<AppTheme> = _theme.asStateFlow()

    fun choose(theme: AppTheme) {
        val tag = theme.tag
        if (tag == null) {
            settings.remove(PREFS, KEY)
        } else {
            settings.putString(PREFS, KEY, tag, sync = true)
        }
        _theme.value = theme
    }

    private companion object {
        const val PREFS = "ui"
        const val KEY = "theme"
    }
}
