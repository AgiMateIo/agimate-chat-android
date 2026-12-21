package ru.agimate.mobile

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
import ru.agimate.mobile.core.push.AppVisibility
import ru.agimate.mobile.core.push.PushSync
import ru.agimate.mobile.core.ui.locale.AppLanguages

class AgiMateApp : Application() {

    /**
     * Граф собирается вручную, из [Application]. [AppGraph.pushSync] — функция, а не сам объект:
     * за [PushSync] тянется граф до токенов входа, а те лежат за ключом пользователя и до первой
     * разблокировки после перезагрузки недоступны. `createGraphFactory` создаёт граф, но [PushSync]
     * в нём не инстанцирует; первым его трогает обращение `graph.pushSync()` — и только там, где
     * пуши пора поднимать. Иначе процесс, поднятый пушем на запертом телефоне, падал бы на
     * создании графа, не дойдя ни до одной нашей строки.
     */
    val graph: AppGraph by lazy { createGraphFactory<AppGraph.Factory>().create(this) }

    /**
     * Выбранный язык до Android 13 приходится подставлять самим, и контексту приложения — тоже:
     * из него берёт строки уведомление, а оно рисуется, когда ни одного экрана может не быть.
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguages.applyTo(base))
    }

    override fun onCreate() {
        super.onCreate()
        // Настройка глобальная и на процесс одна: вызов из экрана вью менял бы поведение всех
        // WebView приложения. В release отладка выключена — иначе инспектор получил бы доступ к
        // содержимому чужого документа, который вью показывает.
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        registerActivityLifecycleCallbacks(graph.visibility)
        // Пуш на закрытом приложении поднимает процесс и приходит сюда: слушатели должны стоять к
        // этому моменту, а экранов может не быть вовсе.
        if (UserManagerCompat.isUserUnlocked(this)) graph.pushSync().start() else startPushOnUnlock()
    }

    /**
     * Запертый телефон: поднимать пуши нечем — и вход, и отметки о подписках лежат за ключом
     * пользователя. Ждём разблокировку и начинаем тогда: процесс, поднятый в этом окне, живёт
     * дальше как обычный, и без этого дожил бы до конца без единой подписки.
     *
     * `RECEIVER_NOT_EXPORTED` — потому что отправитель здесь только система; чужим приложениям
     * будить нас этим незачем, да и `ACTION_USER_UNLOCKED` они послать не могут.
     */
    private fun startPushOnUnlock() {
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    unregisterReceiver(this)
                    graph.pushSync().start()
                }
            },
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}
