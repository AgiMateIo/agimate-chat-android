package ru.agimate.mobile.core.onboarding

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.agimate.mobile.core.platform.SettingsStore

/**
 * Видел ли человек рассказ о приложении.
 *
 * Хранится номер, а не «да»: через год интро может рассказать о чём-то новом, и тогда его нужно
 * показать тем, кто видел старое. С числом это правка одной константы, с флагом — второй ключ и
 * разбирательство, что значит их сочетание.
 *
 * Хранилище обычное, не device-protected — в отличие от языка. Язык читается до первой
 * разблокировки, потому что уведомление поднимает процесс на запертом телефоне; интро же видит
 * только тот, кто уже смотрит на экран. Имена файла и ключа — часть формата хранения: прежний
 * Android-код писал их в SharedPreferences, и после обновления отметка должна читаться там же.
 */
@SingleIn(AppScope::class)
class OnboardingStore @Inject constructor(
    private val settings: SettingsStore,
) {
    private val _seen = MutableStateFlow(settings.getInt(PREFS, KEY, 0) >= VERSION)

    /** `true` — рассказывать больше нечего, экран входа показывается сразу. */
    val seen: StateFlow<Boolean> = _seen.asStateFlow()

    fun markSeen() {
        settings.putInt(PREFS, KEY, VERSION, sync = false)
        _seen.value = true
    }

    /**
     * Показать рассказ ещё раз — со ссылки на экране входа.
     *
     * Отметка на диске при этом не трогается: человек попросил перечитать сейчас, а не забыть, что
     * уже читал. Поэтому закрытое на середине приложение в следующий раз откроется на входе, а не
     * снова на интро.
     */
    fun replay() {
        _seen.value = false
    }

    private companion object {
        const val PREFS = "agimate.onboarding"
        const val KEY = "seen_version"

        /** Поднимается, когда интро меняется настолько, что его стоит показать заново. */
        const val VERSION = 1
    }
}
