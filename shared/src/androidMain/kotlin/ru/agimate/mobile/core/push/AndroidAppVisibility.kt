package ru.agimate.mobile.core.push

import android.app.Activity
import android.app.Application
import android.os.Bundle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicInteger
import ru.agimate.mobile.core.platform.AppVisibility

/**
 * Временная Android-реализация [AppVisibility] на колбэках жизненного цикла Activity.
 *
 * Считаем по started, а не по resumed: у приложения поверх диалога или в разделённом экране
 * уведомление тоже лишнее.
 *
 * `@ContributesBinding` не ставим намеренно: у класса два супертипа (интерфейс контракта и
 * `Application.ActivityLifecycleCallbacks`), а Metro 1.5.2 не умеет выбирать привязываемый тип без
 * `boundType`. Поэтому интерфейс привязан явным `@Provides` в `AndroidBindings`.
 */
@SingleIn(AppScope::class)
class AndroidAppVisibility @Inject constructor() : Application.ActivityLifecycleCallbacks, AppVisibility {

    private val started = AtomicInteger(0)

    override val visible: Boolean get() = started.get() > 0

    override fun onActivityStarted(activity: Activity) {
        started.incrementAndGet()
    }

    override fun onActivityStopped(activity: Activity) {
        started.decrementAndGet()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
