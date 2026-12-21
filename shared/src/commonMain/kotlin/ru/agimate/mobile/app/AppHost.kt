package ru.agimate.mobile.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metro.createGraphFactory
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import ru.agimate.mobile.core.di.AppGraph
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.LocalAppConfig
import ru.agimate.mobile.core.platform.LocalBrowserLauncher
import ru.agimate.mobile.core.platform.LocalExternalActions
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.platform.PlatformCapabilities
import ru.agimate.mobile.core.push.PushChatTarget
import ru.agimate.mobile.core.ui.LocalAppRecreate
import ru.agimate.mobile.core.ui.format.LocalTimeFormat
import ru.agimate.mobile.core.ui.locale.LocalAppLocale
import ru.agimate.mobile.core.ui.theme.AgiMateTheme
import ru.agimate.mobile.core.ui.theme.LocalMotionScale
import ru.agimate.mobile.core.ui.theme.isDark
import ru.agimate.mobile.navigation.AppRoot

/**
 * Точка сборки приложения: владеет графом DI и состоянием корня, общим для всех платформ.
 *
 * Платформенные зависимости приходят из [PlatformDeps]; Android и desktop передают своё. Граф
 * собирается вручную из [PlatformDeps]. [AppGraph.pushSync] — функция, а не сам объект: за
 * `PushSync` тянется граф до токенов входа, а те лежат за ключом пользователя и до первой
 * разблокировки после перезагрузки недоступны. `createGraphFactory` создаёт граф, но `PushSync`
 * в нём не инстанцирует; первым его трогает обращение `graph.pushSync()` в платформенном старте
 * — и только там, где пуши пора поднимать. Иначе процесс, поднятый пушем на запертом телефоне,
 * падал бы на создании графа, не дойдя ни до одной нашей строки.
 *
 * События жизненного цикла (диплинк, пуш, возврат в приложение) платформа передаёт сюда, а
 * отрисовку ведёт [App].
 */
class AppHost(val deps: PlatformDeps) {

    val config: AppConfig get() = deps.config
    val capabilities: PlatformCapabilities get() = deps.capabilities

    val graph: AppGraph by lazy { createGraphFactory<AppGraph.Factory>().create(deps) }

    val controller: AppController get() = graph.appController

    /** Пришли из браузера по ссылке возврата: код входа или доказательство привязки. */
    fun onDeepLink(url: String?) {
        controller.onRedirect(url)
    }

    /** Тап по уведомлению: запомнить переписку до тех пор, пока навигация её не заберёт. */
    fun onPushTarget(target: PushChatTarget?) {
        controller.onPushChat(target)
    }

    /**
     * Приложение вернулось на передний план. Сначала перечитываем выбранный язык из системы,
     * затем обновляем сессию и чиним зависший вход.
     */
    fun onAppResumed() {
        graph.localeProvider.sync()
        controller.onAppResumed()
    }

    /**
     * Корень интерфейса: собирает состояние из [AppController], раскладывает платформенные
     * значения по `CompositionLocal` и рисует [AppRoot].
     *
     * [onRecreate] нужно платформам, где тема или язык применяются только при пересоздании корня
     * (Android); desktop оставляет действие по умолчанию пустым.
     */
    @Composable
    fun App(onRecreate: () -> Unit = {}) {
        val host = this
        val controller = host.controller
        val graph = host.graph

        val session by controller.session.collectAsStateWithLifecycle()
        val login by controller.login.collectAsStateWithLifecycle()
        val onboardingSeen by controller.onboardingSeen.collectAsStateWithLifecycle()
        val pendingChat by controller.pendingChat.collectAsStateWithLifecycle()
        val selectedLocale by graph.localeProvider.selected.collectAsStateWithLifecycle()
        val theme by graph.themeController.theme.collectAsStateWithLifecycle()

        CompositionLocalProvider(
            LocalMetroViewModelFactory provides graph.metroViewModelFactory,
            LocalAppConfig provides host.config,
            LocalPlatformCapabilities provides host.capabilities,
            LocalMotionScale provides graph.motionScale,
            LocalTimeFormat provides graph.timeFormat,
            LocalBrowserLauncher provides graph.browserLauncher,
            LocalExternalActions provides graph.externalActions,
            LocalAppRecreate provides onRecreate,
        ) {
            LocalAppLocale.Provider(value = selectedLocale) {
                AgiMateTheme(darkTheme = theme.isDark(isSystemInDarkTheme())) {
                    AppRoot(
                        session = session,
                        login = login,
                        onboardingSeen = onboardingSeen,
                        pendingChat = pendingChat,
                        onPendingChatHandled = controller::onPendingChatHandled,
                        onOnboardingDone = controller::finishOnboarding,
                        onReplayOnboarding = controller::replayOnboarding,
                        onProvider = controller::beginLogin,
                        onRefreshSession = controller::onAppResumed,
                        onSignOut = controller::signOut,
                    )
                }
            }
        }
    }
}
