package ru.agimate.mobile.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.core.os.UserManagerCompat
import ru.agimate.mobile.core.push.AndroidAppVisibility

/**
 * Зовётся из `Application.onCreate`: настройка WebView, видимость и подъём пушей.
 *
 * Всё, что общее у платформ, живёт в [AppHost]; сюда вынесено только Android-специфичное.
 */
fun AppHost.startAndroid() {
    val application = (deps as AndroidPlatformDeps).application
    // Настройка глобальная и на процесс одна: вызов из экрана вью менял бы поведение всех
    // WebView приложения. В release отладка выключена — иначе инспектор получил бы доступ к
    // содержимому чужого документа, который вью показывает.
    WebView.setWebContentsDebuggingEnabled(config.debug)
    application.registerActivityLifecycleCallbacks(graph.visibility as AndroidAppVisibility)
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
private fun AppHost.startPushOnUnlock(application: Application) {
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
