package ru.agimate.mobile.core.platform

import android.content.Context
import android.provider.Settings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.core.di.ApplicationContext

/**
 * Временная Android-реализация [MotionScale]: анимации выключены, если в настройках телефона
 * масштаб длительности анимаций равен нулю.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidMotionScale @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : MotionScale {

    // Значение читается по обращению, а не запоминается в конструкторе: граф живёт дольше
    // активности, а настройка могла смениться между её пересозданиями.
    override val reducedMotion: Boolean
        get() = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
}
