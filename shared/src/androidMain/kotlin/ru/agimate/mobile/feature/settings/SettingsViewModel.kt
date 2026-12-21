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
import ru.agimate.mobile.core.auth.SessionManager
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText

/**
 * Настройки, у которых есть состояние за пределами экрана. Язык и тема сюда не попадают: их
 * хранит система либо `SharedPreferences`, и переживать пересоздание они должны сами.
 */
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class SettingsViewModel @Inject constructor(
    private val origins: OriginProvider,
    private val sessionManager: SessionManager,
    private val config: AppConfig,
) : ViewModel() {

    val origin: StateFlow<String> = origins.origin

    val originEditable: Boolean = config.allowOriginOverride

    private val _originError = MutableStateFlow<UiText?>(null)
    val originError: StateFlow<UiText?> = _originError.asStateFlow()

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
}
