package ru.agimate.mobile.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.core.os.UserManagerCompat
import dev.zacsweers.metro.createGraphFactory
import ru.agimate.mobile.core.di.AppGraph
import ru.agimate.mobile.core.platform.AppConfig

/**
 * Точка сборки приложения: владеет графом DI и тем, что поднимается от Application.
 * В этой фазе живёт в androidMain и покрывает запуск Android; событийный API дизайна §6.1
 * (onDeepLink, onPushTarget, onAppResumed, Composable-корень App()) и перенос в commonMain —
 * фаза 4, когда UI переедет в commonMain.
 *
 * Граф собирается вручную, из [AndroidPlatformDeps]. [AppGraph.pushSync] — функция, а не сам
 * объект: за `PushSync` тянется граф до токенов входа, а те лежат за ключом пользователя и до
 * первой разблокировки после перезагрузки недоступны. `createGraphFactory` создаёт граф, но
 * `PushSync` в нём не инстанцирует; первым его трогает обращение `graph.pushSync()` в [start] —
 * и только там, где пуши пора поднимать. Иначе процесс, поднятый пушем на запертом телефоне,
 * падал бы на создании графа, не дойдя ни до одной нашей строки.
 */
class AppHost(
    val config: AppConfig,
    val deps: AndroidPlatformDeps,
) {
    val graph: AppGraph by lazy { createGraphFactory<AppGraph.Factory>().create(deps) }

    /** Зовётся из Application.onCreate: настройка WebView, видимость и подъём пушей. */
    fun start() {
        val application = deps.application
        // Настройка глобальная и на процесс одна: вызов из экрана вью менял бы поведение всех
        // WebView приложения. В release отладка выключена — иначе инспектор получил бы доступ к
        // содержимому чужого документа, который вью показывает.
        WebView.setWebContentsDebuggingEnabled(config.debug)
        application.registerActivityLifecycleCallbacks(graph.visibility)
        // Пуш на закрытом приложении поднимает процесс и приходит сюда: слушатели должны стоять к
        // этому моменту, а экранов может не быть вовсе.
        if (UserManagerCompat.isUserUnlocked(application)) graph.pushSync().start() else startPushOnUnlock(application)
    }

    /**
     * Запертый телефон: поднимать пуши нечем — и вход, и отметки о подписках лежат за ключом
     * пользователя. Ждём разблокировку и начинаем тогда: процесс, поднятый в этом окне, живёт
     * дальше как обычный, и без этого дожил бы до конца без единой подписки.
     *
     * `RECEIVER_NOT_EXPORTED` — потому что отправитель здесь только система; чужим приложениям
     * будить нас этим незачем, да и `ACTION_USER_UNLOCKED` они послать не могут.
     */
    private fun startPushOnUnlock(application: Application) {
        ContextCompat.registerReceiver(
            application,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    application.unregisterReceiver(this)
                    graph.pushSync().start()
                }
            },
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}
