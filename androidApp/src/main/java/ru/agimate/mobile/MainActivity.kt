package ru.agimate.mobile

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import ru.agimate.mobile.app.AppHost
import ru.agimate.mobile.core.auth.CustomTabs
import ru.agimate.mobile.core.platform.LocalAppConfig
import ru.agimate.mobile.core.platform.LocalBrowserLauncher
import ru.agimate.mobile.core.platform.LocalExternalActions
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.push.PushExtras
import ru.agimate.mobile.core.ui.LocalAppRecreate
import ru.agimate.mobile.core.ui.format.LocalTimeFormat
import ru.agimate.mobile.core.ui.locale.AppLanguages
import ru.agimate.mobile.core.ui.locale.LocalAppLocale
import ru.agimate.mobile.core.ui.theme.AgiMateTheme
import ru.agimate.mobile.core.ui.theme.AppThemes
import ru.agimate.mobile.core.ui.theme.DarkColors
import ru.agimate.mobile.core.ui.theme.LightColors
import ru.agimate.mobile.core.ui.theme.LocalMotionScale
import ru.agimate.mobile.core.ui.theme.isDark
import ru.agimate.mobile.navigation.AppRoot

class MainActivity : ComponentActivity() {

    private val host: AppHost get() = (application as AgiMateApplication).host
    private val viewModel: MainViewModel by viewModels { host.graph.metroViewModelFactory }

    // Язык и тема подменяют конфигурацию у одного и того же контекста, поэтому идут цепочкой.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppThemes.applyTo(AppLanguages.applyTo(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Активность объявлена singleTask: возврат из Custom Tabs приходит сюда, а не поднимает
        // второй экземпляр. Первый intent разбираем здесь, последующие — в onNewIntent.
        viewModel.onRedirect(intent?.data)
        viewModel.onPushChat(PushExtras.target(intent))

        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) viewModel.onAppResumed()
            }
        )

        setContent {
            val locale by host.graph.localeProvider.selected.collectAsStateWithLifecycle()
            val theme by host.graph.themeController.theme.collectAsStateWithLifecycle()
            CompositionLocalProvider(
                LocalMetroViewModelFactory provides host.graph.metroViewModelFactory,
                LocalAppConfig provides host.config,
                LocalPlatformCapabilities provides host.deps.capabilities,
                LocalBrowserLauncher provides host.graph.browserLauncher,
                LocalExternalActions provides host.graph.externalActions,
                LocalMotionScale provides host.graph.motionScale,
                LocalTimeFormat provides host.graph.timeFormat,
                LocalAppRecreate provides { recreate() },
            ) {
                LocalAppLocale.Provider(locale) {
                    AgiMateTheme(darkTheme = theme.isDark(isSystemInDarkTheme())) {
                        val session by viewModel.session.collectAsStateWithLifecycle()
                        val login by viewModel.login.collectAsStateWithLifecycle()
                        val pendingChat by viewModel.pendingChat.collectAsStateWithLifecycle()
                        val onboardingSeen by viewModel.onboardingSeen.collectAsStateWithLifecycle()

                        AppRoot(
                            session = session,
                            login = login,
                            onboardingSeen = onboardingSeen,
                            pendingChat = pendingChat,
                            onPendingChatHandled = viewModel::onPendingChatHandled,
                            onOnboardingDone = viewModel::finishOnboarding,
                            onReplayOnboarding = viewModel::replayOnboarding,
                            onProvider = { provider ->
                                val uri = viewModel.beginLogin(provider)
                                val opened = CustomTabs.open(
                                    context = this,
                                    uri = uri,
                                    toolbarColor = LightColors.background.toArgb(),
                                    darkToolbarColor = DarkColors.background.toArgb(),
                                )
                                if (!opened) viewModel.onBrowserUnavailable()
                            },
                            onRefreshSession = viewModel::onAppResumed,
                            onSignOut = viewModel::signOut,
                        )

                        LaunchedEffect(login.message) {
                            // Сообщение живёт до следующего действия — гасить по таймеру не надо.
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.onRedirect(intent.data)
        viewModel.onPushChat(PushExtras.target(intent))
    }
}
