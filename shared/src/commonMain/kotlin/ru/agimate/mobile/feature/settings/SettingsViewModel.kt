package ru.agimate.mobile.feature.settings

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.LocaleProvider
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.core.ui.theme.AppTheme
import ru.agimate.mobile.core.ui.theme.ThemeController
import ru.agimate.mobile.data.session.SessionManager

/**
 * Настройки, у которых есть состояние за пределами экрана.
 *
 * Адрес сервера хранит [OriginProvider], а язык и тему — [LocaleProvider] и [ThemeController]:
 * выбранный язык принадлежит системе (Android 13+ через `LocaleManager`) или хранилищу настроек,
 * тема — `SettingsStore`, и переживать пересоздание они должны сами, без чьего-либо участия.
 * ViewModel только отдаёт их состояние экрану и переводит действия в вызовы контрактов.
 */
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class SettingsViewModel @Inject constructor(
    private val origins: OriginProvider,
    private val sessionManager: SessionManager,
    private val config: AppConfig,
    private val locales: LocaleProvider,
    private val themes: ThemeController,
) : ViewModel() {

    val origin: StateFlow<String> = origins.origin

    val originEditable: Boolean = config.allowOriginOverride

    /** Адрес по умолчанию из сборки — к нему возвращает выключение переключателя своего сервера. */
    val defaultOrigin: String = config.apiOrigin

    /** Выбранный язык приложения; `null` — «как в системе». */
    val locale: StateFlow<String?> = locales.selected

    /** Текущая тема интерфейса. */
    val theme: StateFlow<AppTheme> = themes.theme

    private val _originError = MutableStateFlow<UiText?>(null)
    val originError: StateFlow<UiText?> = _originError.asStateFlow()

    /**
     * Сохраняет и применяет язык.
     *
     * Возвращает `true`, если экран нужно пересоздать своими руками: так устроено до Android 13,
     * где язык применяется через `attachBaseContext`. На Android 13+ `LocaleManager` перезапускает
     * активность сам, и повторное пересоздание дало бы второй перезапуск подряд.
     */
    fun chooseLanguage(tag: String?): Boolean = locales.choose(tag)

    /** Сохраняет тему; применить её к активности экран сможет только после пересоздания. */
    fun chooseTheme(theme: AppTheme) {
        themes.choose(theme)
    }

    /**
     * Смена адреса перечитывает сессию: на новом сервере человек либо не вошёл, либо это вообще
     * другой человек, и показывать до следующего запуска старый профиль нельзя.
     */
    fun changeOrigin(value: String) {
        if (origins.override(value)) {
            _originError.value = null
            sessionManager.refresh()
        } else {
            _originError.value = uiText(Res.string.settings_bad_origin)
        }
    }

    /**
     * Возврат на сервер сборки. Сессию перечитываем по той же причине, что и при смене адреса:
     * на стандартном сервере человек может быть уже не тем, кем был на своём.
     */
    fun useDefaultServer() {
        origins.reset()
        _originError.value = null
        sessionManager.refresh()
    }
}
