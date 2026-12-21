package ru.agimate.mobile

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import ru.agimate.mobile.app.AppHost
import ru.agimate.mobile.core.push.PushExtras
import ru.agimate.mobile.core.ui.locale.AppLanguages
import ru.agimate.mobile.core.ui.theme.AppThemes

class MainActivity : ComponentActivity() {

    private val host: AppHost get() = (application as AgiMateApplication).host

    // Язык и тема подменяют конфигурацию у одного и того же контекста, поэтому идут цепочкой.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppThemes.applyTo(AppLanguages.applyTo(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Активность объявлена singleTask: возврат из Custom Tabs приходит сюда, а не поднимает
        // второй экземпляр. Первый intent разбираем здесь, последующие — в onNewIntent.
        host.onDeepLink(intent?.data?.toString())
        host.onPushTarget(PushExtras.target(intent))

        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) host.onAppResumed()
            }
        )

        setContent {
            host.App(onRecreate = { recreate() })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        host.onDeepLink(intent.data?.toString())
        host.onPushTarget(PushExtras.target(intent))
    }
}
