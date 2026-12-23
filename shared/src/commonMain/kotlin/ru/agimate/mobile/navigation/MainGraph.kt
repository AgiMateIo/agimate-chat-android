package ru.agimate.mobile.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.ResizeMode
import androidx.compose.animation.SharedTransitionScope.ResizeMode.Companion.RemeasureToBounds
import androidx.compose.animation.SharedTransitionScope.ResizeMode.Companion.scaleToBounds
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.DefaultNavTransitions
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.savedstate.read
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.platform.LocalAppConfig
import ru.agimate.mobile.core.platform.LocalBrowserLauncher
import ru.agimate.mobile.core.platform.LocalExternalActions
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.platform.rememberFilePicker
import ru.agimate.mobile.core.platform.rememberNotificationPermission
import ru.agimate.mobile.core.platform.rememberPhotoPicker
import ru.agimate.mobile.core.platform.rememberSaveGate
import ru.agimate.mobile.core.push.PushChatTarget
import ru.agimate.mobile.core.ui.AgiBackHandler
import ru.agimate.mobile.core.ui.locale.LocalAppLocale
import ru.agimate.mobile.core.ui.theme.AgiMotion
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.data.files.StoredFile
import ru.agimate.mobile.feature.authmethods.AuthMethodsScreen
import ru.agimate.mobile.feature.chat.ChatScreen
import ru.agimate.mobile.feature.chat.ChatViewModel
import ru.agimate.mobile.feature.chat.MessageActions
import ru.agimate.mobile.feature.chat.plansUrl
import ru.agimate.mobile.feature.contacts.ContactsScreen
import ru.agimate.mobile.feature.contacts.ContactsViewModel
import ru.agimate.mobile.feature.createagent.CreateAgentScreen
import ru.agimate.mobile.feature.createagent.CreateAgentViewModel
import ru.agimate.mobile.feature.files.FileActions
import ru.agimate.mobile.feature.files.FilesScope
import ru.agimate.mobile.feature.files.FilesScreen
import ru.agimate.mobile.feature.files.FilesViewModel
import ru.agimate.mobile.feature.profile.ProfileScreen
import ru.agimate.mobile.feature.profile.ProfileViewModel
import ru.agimate.mobile.feature.settings.SettingsScreen
import ru.agimate.mobile.feature.views.AgentViewScreen
import ru.agimate.mobile.feature.views.AgentViewViewModel
import ru.agimate.mobile.feature.views.ViewsScreen
import ru.agimate.mobile.feature.views.ViewsViewModel

/** Маршруты внутри продукта. Собраны в одном месте, чтобы строки не разъезжались по экранам. */
object Routes {
    const val CONTACTS = "contacts"
    /** Пустая правая колонка широкой раскладки: агент ещё не выбран. */
    const val WIDE_EMPTY = "wide-empty"
    const val CREATE_AGENT = "create-agent"
    const val PROFILE = "profile"
    const val SETTINGS = "settings"
    const val AUTH_METHODS = "auth-methods"
    const val FILES = "files"

    const val CHAT =
        "chat?agentId={agentId}&sessionId={sessionId}&new={new}&agentName={agentName}&agentEnabled={agentEnabled}"

    /**
     * Адрес чата. Все параметры необязательны: черновик агента — это `agentId` без `sessionId`,
     * явный «Новый чат» — `new = true`, а неизвестное имя или выключенность агента опускаются,
     * чтобы адрес оставался коротким и стабильным.
     */
    fun chat(
        agentId: String?,
        sessionId: String? = null,
        new: Boolean = false,
        agentName: String = "",
        agentEnabled: Boolean = true,
    ): String {
        val params = buildList {
            agentId?.takeIf { it.isNotBlank() }?.let { add("agentId=${encodeRouteArg(it)}") }
            sessionId?.takeIf { it.isNotBlank() }?.let { add("sessionId=${encodeRouteArg(it)}") }
            if (new) add("new=1")
            if (agentName.isNotBlank()) add("agentName=${encodeRouteArg(agentName)}")
            if (!agentEnabled) add("agentEnabled=0")
        }
        return if (params.isEmpty()) "chat" else "chat?" + params.joinToString("&")
    }

    /** Вью агента. `agentId` обязателен — без него список не у кого спросить. */
    const val AGENT_VIEWS = "agent-views/{agentId}?agentName={agentName}"

    fun agentViews(agentId: String, agentName: String) =
        "agent-views/${encodeRouteArg(agentId)}?agentName=${encodeRouteArg(agentName)}"

    /** Одна вью на весь экран. Сегменты кодируются: id приходят с сервера, а не из констант. */
    const val AGENT_VIEW = "agent-view/{agentId}/{sessionId}/{toolCallId}"

    fun agentView(agentId: String, sessionId: String, toolCallId: String) =
        "agent-view/${encodeRouteArg(agentId)}/${encodeRouteArg(sessionId)}/${encodeRouteArg(toolCallId)}"
}

/**
 * Процентное кодирование аргумента маршрута по UTF-8 байтам: неразрешёнными остаются только
 * `A-Z a-z 0-9 - _ . ~`, остальное — `%XX` заглавными.
 *
 * Своё, а не платформенное `Uri.encode`: общий код живёт на обеих платформах, а кириллица, пробел
 * и `/` в идентификаторах не должны дробить сегмент маршрута или добавлять query.
 */
internal fun encodeRouteArg(value: String): String {
    val bytes = value.encodeToByteArray()
    val out = StringBuilder(bytes.size)
    for (byte in bytes) {
        val code = byte.toInt() and 0xFF
        if (code in 0x41..0x5A || code in 0x61..0x7A || code in 0x30..0x39 ||
            code == 0x2D || code == 0x5F || code == 0x2E || code == 0x7E
        ) {
            out.append(code.toChar())
        } else {
            out.append('%')
            out.append(HEX[code shr 4])
            out.append(HEX[code and 0x0F])
        }
    }
    return out.toString()
}

private const val HEX = "0123456789ABCDEF"

private fun optionalArg(name: String) = navArgument(name) {
    type = NavType.StringType
    nullable = true
    defaultValue = null
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MainGraph(
    onSignOut: () -> Unit,
    pendingChat: PushChatTarget? = null,
    onPendingChatHandled: () -> Unit = {},
    navController: NavHostController = rememberNavController(),
) {
    rememberNotificationPermission()
    val capabilities = LocalPlatformCapabilities.current

    // Тап по уведомлению открывает переписку. `popUpTo` вместо `launchSingleTop`: последний
    // переиспользует запись маршрута вместе с её `ViewModelStore`, и пуш другой переписки при
    // открытом чате оставил бы старый `ChatViewModel` со старым id, не запустив `init`.
    LaunchedEffect(pendingChat) {
        val target = pendingChat ?: return@LaunchedEffect
        navController.navigate(
            Routes.chat(
                agentId = target.agentId,
                sessionId = target.sessionId,
                agentName = target.agentName,
            )
        ) {
            popUpTo(Routes.CHAT) { inclusive = true }
        }
        onPendingChatHandled()
    }

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        val sharedScope = this
        val boundsTransform = BoundsTransform { _, _ ->
            tween(AgiMotion.nav, easing = AgiMotion.standard)
        }
        val navFade = tween<Float>(AgiMotion.nav, easing = AgiMotion.standard)

        NavHost(
            navController = navController,
            startDestination = Routes.CONTACTS,
            modifier = Modifier.fillMaxSize(),
            enterTransition = {
                if (isContactsToChat()) fadeIn(navFade)
                else DefaultNavTransitions.enterTransition.invoke(this)
            },
            exitTransition = {
                if (isContactsToChat()) fadeOut(navFade)
                else DefaultNavTransitions.exitTransition.invoke(this)
            },
            popEnterTransition = {
                if (isChatToContacts()) fadeIn(navFade)
                else DefaultNavTransitions.enterTransition.invoke(this)
            },
            popExitTransition = {
                if (isChatToContacts()) fadeOut(navFade)
                else DefaultNavTransitions.exitTransition.invoke(this)
            },
            predictivePopEnterTransition = { swipeEdge ->
                if (isChatToContacts()) fadeIn(navFade)
                else DefaultNavTransitions.predictivePopEnterTransition.invoke(this, swipeEdge)
            },
            predictivePopExitTransition = { swipeEdge ->
                if (isChatToContacts()) fadeOut(navFade)
                else DefaultNavTransitions.predictivePopExitTransition.invoke(this, swipeEdge)
            },
        ) {
            // `enterTransition = null` выбирает перегрузку `composable` с приёмником
            // `AnimatedContentScope`, а он же — `AnimatedVisibilityScope` для shared-bounds.
            // Значение `null` само по себе означает «наследовать переходы NavHost».
            composable(
                route = Routes.CONTACTS,
                enterTransition = null,
            ) { _ ->
                val visibilityScope = this
                val viewModel: ContactsViewModel = metroViewModel()
                val state by viewModel.state.collectAsStateWithLifecycle()

                ContactsScreen(
                    state = state,
                    onQueryChange = viewModel::onQueryChange,
                    onContactClick = { contact ->
                        // Тап по контакту — это «написать». Сессию заводит сам чат при первом
                        // сообщении, а стартовую выбирает правило входа по первой странице списка.
                        navController.navigate(
                            Routes.chat(
                                agentId = contact.agentId,
                                agentName = contact.name,
                                agentEnabled = contact.enabled,
                            )
                        )
                    },
                    onCreateAgent = { navController.navigate(Routes.CREATE_AGENT) },
                    onProfile = { navController.navigate(Routes.PROFILE) },
                    onRetry = { viewModel.load() },
                    onResume = { viewModel.load(refresh = true) },
                    rowModifier = { agentId ->
                        sharedScope.chatWindowSharedBounds(
                            agentId = agentId,
                            visibilityScope = visibilityScope,
                            enter = fadeIn(navFade),
                            exit = fadeOut(navFade),
                            boundsTransform = boundsTransform,
                            resizeMode = scaleToBounds(
                                ContentScale.FillWidth,
                                Alignment.TopStart,
                            ),
                        )
                    },
                    headModifier = { agentId ->
                        sharedScope.agentHeadSharedBounds(
                            agentId = agentId,
                            visibilityScope = visibilityScope,
                            enter = fadeIn(navFade),
                            exit = fadeOut(navFade),
                            boundsTransform = boundsTransform,
                        )
                    },
                )
            }

            // Как и у контактов, `enterTransition = null` нужен ради приёмника
            // `AnimatedContentScope` в лямбде, а переходы маршрут по-прежнему наследует от NavHost.
            composable(
                route = Routes.CHAT,
                arguments = listOf(
                    optionalArg("agentId"),
                    optionalArg("sessionId"),
                    optionalArg("new"),
                    optionalArg("agentName"),
                    optionalArg("agentEnabled"),
                ),
                enterTransition = null,
            ) { entry ->
                val visibilityScope = this
                val entryAgentId = entry.arguments?.read { getStringOrNull("agentId") }
                    ?.takeIf { it.isNotBlank() }
                val entrySessionId = entry.arguments?.read { getStringOrNull("sessionId") }
                    ?.takeIf { it.isNotBlank() }
                // Недостижимый через `Routes.chat` адрес: без агента и переписки решать нечего, а
                // `new=1` без агента — тот же случай: черновик без агента нечем адресовать.
                if (entryAgentId == null && entrySessionId == null) {
                    LaunchedEffect(Unit) { navController.popBackStack() }
                    return@composable
                }
                val viewModel: ChatViewModel = assistedMetroViewModel()
                val state by viewModel.state.collectAsStateWithLifecycle()

                // Черновик записывается по остановке экрана, а не в `onCleared`: до того дела доходит
                // не всегда — процесс убивают и без разрушения модели, — а набранное к этому моменту
                // уже жалко.
                LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.persistDraft() }

                // Файлы и снимки приходят уже источниками загрузки: платформенный адрес остаётся
                // внутри пикера, а до ViewModel доезжает общий `UploadSource`.
                val picker = rememberFilePicker { sources -> viewModel.addAttachments(sources) }

                // Снимок камерой — такой же источник вложения, как диск: дальше по конвейеру едет
                // обычный `UploadSource`, и загрузке всё равно, откуда он взялся.
                val camera = rememberPhotoPicker(
                    onFailed = viewModel::onPhotoFailed,
                    onPhoto = { source -> viewModel.addAttachments(listOf(source)) },
                )

                val siteOrigin = LocalAppConfig.current.siteOrigin
                val language = LocalAppLocale.current
                val browserLauncher = LocalBrowserLauncher.current
                val externalActions = LocalExternalActions.current
                val plansScope = rememberCoroutineScope()

                // До Android 10 сохранение требует разрешения, и спросить его может только экран.
                val save = rememberSaveGate(onDenied = viewModel::onSaveDenied)
                val actions = remember(viewModel, save) {
                    MessageActions(
                        onCopy = viewModel::copyMessage,
                        onShare = viewModel::shareMessage,
                        onOpenFile = viewModel::openAttachment,
                        onSaveFile = { attachment -> save { viewModel.saveAttachment(attachment) } },
                        onShareFile = viewModel::shareAttachment,
                        onImageFailed = viewModel::onImageFailed,
                    )
                }

                // Файлы открываются поверх переписки, а не отдельным маршрутом: назад надо вернуть не
                // строку, а выбранный файл, и маршруту пришлось бы возить его сериализованным.
                //
                // Поводов два, и области у них разные. Из меню переписки смотрят её вложения — там
                // фильтр по этой переписке, и тап открывает файл. Со скрепки выбирают, что приложить, —
                // а приложить можно любой свой файл, и фильтра там нет.
                var files by rememberSaveable { mutableStateOf<FilesMode?>(null) }
                if (files != null) {
                    AgiBackHandler { files = null }
                    Files(
                        scope = if (files == FilesMode.Pick) {
                            FilesScope.All
                        } else {
                            // Просмотр вложений возможен только у существующей переписки: у черновика
                            // их ещё нет.
                            state.activeSessionId?.let { FilesScope.Session(it) } ?: FilesScope.All
                        },
                        onBack = { files = null },
                        onPick = if (files == FilesMode.Pick) {
                            { file -> viewModel.attachStored(file); files = null }
                        } else {
                            null
                        },
                    )
                    return@composable
                }

                // Переписка открыта ровно тогда, когда она на экране, — и это не то же самое, что
                // «модель жива». Эффект стоит после ветки с файлами намеренно: вложения открываются
                // поверх переписки внутри того же маршрута, и уход в них — такой же уход с экрана,
                // как переход вперёд по навигации. Уведомлениям нужно знать именно это.
                //
                // Ключ — сама модель, а не активный id: ленивое создание меняет id внутри той же
                // модели, и перезапуск эффекта закрыл бы и заново открыл ту же переписку зря.
                LifecycleResumeEffect(viewModel) {
                    viewModel.onScreenShown()
                    onPauseOrDispose { viewModel.onScreenHidden() }
                }

                val plansToolbar = AgiTheme.colors.surface.toArgb()
                // `ChatViewModel` берёт id из того же аргумента маршрута синхронно при создании,
                // поэтому отдельный fallback на `entryAgentId` ничего не добавил бы.
                val sharedAgentId = state.agentId
                val windowModifier: Modifier = if (sharedAgentId != null) {
                    sharedScope.chatWindowSharedBounds(
                        agentId = sharedAgentId,
                        visibilityScope = visibilityScope,
                        enter = fadeIn(navFade),
                        exit = fadeOut(navFade),
                        boundsTransform = boundsTransform,
                        resizeMode = RemeasureToBounds,
                    )
                } else {
                    Modifier
                }
                val headerAgentModifier: Modifier = if (sharedAgentId != null) {
                    sharedScope.agentHeadSharedBounds(
                        agentId = sharedAgentId,
                        visibilityScope = visibilityScope,
                        enter = fadeIn(navFade),
                        exit = fadeOut(navFade),
                        boundsTransform = boundsTransform,
                    )
                } else {
                    Modifier
                }

                ChatScreen(
                    state = state,
                    fileUrl = viewModel::fileUrl,
                    onBack = { if (state.canNavigateAway) navController.popBackStack() },
                    onInputChange = viewModel::onInputChange,
                    onSend = viewModel::send,
                    onStop = viewModel::stop,
                    onAttachFile = picker,
                    onTakePhoto = camera,
                    onRemoveAttachment = viewModel::removeAttachment,
                    onLoadOlder = viewModel::loadOlder,
                    onRetryLoadOlder = viewModel::retryLoadOlder,
                    onRetryLoad = viewModel::reload,
                    onReachedBottom = viewModel::onReachedBottom,
                    actions = actions,
                    onOpenPlans = {
                        val url = plansUrl(siteOrigin, language)
                        // Страница тарифов открывается платформенным браузером; если браузера нет,
                        // остаётся системное открытие ссылки. Не смог ни тот, ни другой — нажатие
                        // остаётся без последствий, а не роняет чат.
                        plansScope.launch {
                            val opened = browserLauncher.open(url, plansToolbar, plansToolbar)
                            if (!opened) externalActions.openUrl(url)
                        }
                    },
                    onSelectSession = { session ->
                        val agent = state.agentId
                        if (agent != null && state.canNavigateAway &&
                            session.sessionId != state.activeSessionId
                        ) {
                            navController.navigate(
                                Routes.chat(
                                    agentId = agent,
                                    sessionId = session.sessionId,
                                    agentName = state.agentName,
                                    agentEnabled = state.agentEnabled,
                                )
                            ) {
                                popUpTo(Routes.CHAT) { inclusive = true }
                            }
                        }
                    },
                    onNewChat = {
                        val agent = state.agentId
                        if (agent != null && !state.isDraft && state.canNavigateAway) {
                            navController.navigate(
                                Routes.chat(
                                    agentId = agent,
                                    new = true,
                                    agentName = state.agentName,
                                    agentEnabled = state.agentEnabled,
                                )
                            ) {
                                popUpTo(Routes.CHAT) { inclusive = true }
                            }
                        }
                    },
                    onRetrySessions = viewModel::retrySessions,
                    onLoadMoreSessions = viewModel::loadMoreSessions,
                    onRetrySessionLoad = viewModel::retrySessionLoad,
                    onCloseSession = viewModel::closeSession,
                    onOpenFiles = {
                        if (state.activeSessionId != null) files = FilesMode.Browse
                    },
                    onOpenViews = { id ->
                        if (capabilities.agentViews) {
                            navController.navigate(Routes.agentViews(id, state.agentName))
                        }
                    },
                    onPickStored = { files = FilesMode.Pick },
                    onStarter = viewModel::sendStarter,
                    onHideStarter = viewModel::hideStarter,
                    onRename = viewModel::startRename,
                    onRenameConfirm = viewModel::rename,
                    onRenameDismiss = viewModel::dismissRename,
                    onExpandView = viewModel::expandView,
                    onCollapseView = viewModel::collapseView,
                    onRetryView = viewModel::retryView,
                    onOpenFullScreenView = { toolCallId ->
                        val agent = state.agentId
                        val sessionId = state.activeSessionId
                        if (capabilities.agentViews && agent != null && sessionId != null) {
                            navController.navigate(Routes.agentView(agent, sessionId, toolCallId))
                        }
                    },
                    onCallViewTool = viewModel::callViewTool,
                    onViewRendererGone = viewModel::onViewRendererGone,
                    windowModifier = windowModifier,
                    headerAgentModifier = headerAgentModifier,
                )
            }

            // Вью агента открываются из переписки, но живут отдельным маршрутом: страница занимает
            // весь экран, и её «назад» не должен трогать стек переписки, пока она открыта.
            // На платформе без вью маршруты не регистрируются вовсе.
            if (capabilities.agentViews) {
                composable(
                    route = Routes.AGENT_VIEWS,
                    arguments = listOf(
                        navArgument("agentId") { type = NavType.StringType },
                        optionalArg("agentName"),
                    ),
                ) {
                    val viewModel: ViewsViewModel = assistedMetroViewModel()
                    val state by viewModel.state.collectAsStateWithLifecycle()

                    ViewsScreen(
                        state = state,
                        agentName = viewModel.agentName,
                        onBack = { navController.popBackStack() },
                        onOpen = viewModel::open,
                        onCloseOpened = viewModel::close,
                        onReload = viewModel::reload,
                        onRetry = viewModel::load,
                        onCallTool = viewModel::callTool,
                        onRendererGone = viewModel::onRendererGone,
                    )
                }

                // Развёрнутая карточка: тот же хост и те же данные, но на весь экран. Свой экран, а не
                // оверлей: «назад» из него не должно трогать стек переписки.
                composable(
                    route = Routes.AGENT_VIEW,
                    arguments = listOf(
                        navArgument("agentId") { type = NavType.StringType },
                        navArgument("sessionId") { type = NavType.StringType },
                        navArgument("toolCallId") { type = NavType.StringType },
                    ),
                ) {
                    val viewModel: AgentViewViewModel = assistedMetroViewModel()
                    val state by viewModel.state.collectAsStateWithLifecycle()

                    AgentViewScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onRetry = viewModel::retry,
                        onCallTool = viewModel::callTool,
                        onRendererGone = viewModel::onRendererGone,
                    )
                }
            }

            composable(Routes.CREATE_AGENT) {
                val viewModel: CreateAgentViewModel = metroViewModel()
                val state by viewModel.state.collectAsStateWithLifecycle()

                CreateAgentScreen(
                    state = state,
                    onBack = { navController.popBackStack() },
                    onSelect = viewModel::select,
                    onBackToGallery = viewModel::backToGallery,
                    onNameChange = viewModel::onNameChange,
                    onInstructionsChange = viewModel::onInstructionsChange,
                    onToggleInstructions = viewModel::toggleInstructions,
                    onCreate = {
                        // Кнопка завершения ведёт сразу в чат, а не обратно в список.
                        viewModel.create { created ->
                            navController.navigate(
                                Routes.chat(agentId = created.agentId, agentName = created.agentName)
                            ) {
                                popUpTo(Routes.CREATE_AGENT) { inclusive = true }
                            }
                        }
                    },
                    onRetry = viewModel::load,
                )
            }

            composable(Routes.PROFILE) {
                val viewModel: ProfileViewModel = metroViewModel()
                val state by viewModel.state.collectAsStateWithLifecycle()

                ProfileScreen(
                    state = state,
                    onBack = { navController.popBackStack() },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    onAuthMethods = { navController.navigate(Routes.AUTH_METHODS) },
                    onFiles = { navController.navigate(Routes.FILES) },
                    onRevoke = viewModel::revoke,
                    onSignOut = onSignOut,
                )
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.AUTH_METHODS) {
                AuthMethodsScreen(onBack = { navController.popBackStack() })
            }

            // Из профиля — все файлы: сужать их здесь не до чего.
            composable(Routes.FILES) {
                Files(scope = FilesScope.All, onBack = { navController.popBackStack() })
            }
        }
    }
}

/**
 * Экран файлов со всей обвязкой: разрешение на память и действия строки.
 * Общий для двух мест, откуда он открывается, — иначе обвязку пришлось бы писать дважды.
 *
 * Область передаётся вызовом, а не берётся из аргументов маршрута: внутри переписки экран
 * открывается по двум разным поводам, а `metroViewModel` отдаёт им один и тот же [FilesViewModel] —
 * он привязан к записи маршрута, а не к месту вызова.
 */
@Composable
private fun Files(
    scope: FilesScope,
    onBack: () -> Unit,
    onPick: ((StoredFile) -> Unit)? = null,
) {
    val viewModel: FilesViewModel = metroViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel, scope) { viewModel.scope(scope) }

    val save = rememberSaveGate(onDenied = viewModel::onSaveDenied)
    val actions = remember(viewModel, save) {
        FileActions(
            onOpen = viewModel::open,
            onSave = { file -> save { viewModel.save(file) } },
            onShare = viewModel::share,
            onDelete = viewModel::delete,
        )
    }

    FilesScreen(
        state = state,
        fileUrl = viewModel::fileUrl,
        onBack = onBack,
        onQueryChange = viewModel::onQueryChange,
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::load,
        actions = actions,
        onImageFailed = viewModel::onImageFailed,
        onPick = onPick,
    )
}

/** Зачем открыт список файлов: приложить к сообщению или просто посмотреть. */
private enum class FilesMode { Browse, Pick }

/** Возврат из чата в контакты: для него общие элементы перетекают обратно в список. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isChatToContacts(): Boolean =
    initialState.destination.route == Routes.CHAT &&
        targetState.destination.route == Routes.CONTACTS

/** Переход из списка агентов в чат: окно чата раскрывается из строки агента. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isContactsToChat(): Boolean =
    initialState.destination.route == Routes.CONTACTS &&
        targetState.destination.route == Routes.CHAT

/** Ключи общих элементов списка и чата: по ним строка агента и окно находят друг друга. */
private fun chatWindowKey(agentId: String) = "chat-window:$agentId"
private fun agentHeadKey(agentId: String) = "agent-head:$agentId"

/**
 * Общие границы окна чата. В списке строка сжимается без деформации контента
 * (`scaleToBounds`), в чате окно перемеряется под анимируемую высоту (`RemeasureToBounds`).
 */
// Построитель модификатора для shared-bounds: ему нужен контекст SharedTransitionScope
// и запоминание состояния по ключу, поэтому это не extension на Modifier.
@Suppress("ModifierFactoryExtensionFunction")
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.chatWindowSharedBounds(
    agentId: String,
    visibilityScope: AnimatedVisibilityScope,
    enter: EnterTransition,
    exit: ExitTransition,
    boundsTransform: BoundsTransform,
    resizeMode: ResizeMode,
): Modifier = Modifier.sharedBounds(
    sharedContentState = rememberSharedContentState(chatWindowKey(agentId)),
    animatedVisibilityScope = visibilityScope,
    enter = enter,
    exit = exit,
    boundsTransform = boundsTransform,
    resizeMode = resizeMode,
)

/**
 * Общие границы блока «аватар + имя». Enter/exit идут в том же темпе, что и у окна:
 * дефолтная spring-анимация `sharedBounds` длиннее `AgiMotion.nav` и растягивает весь переход.
 */
@Suppress("ModifierFactoryExtensionFunction")
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.agentHeadSharedBounds(
    agentId: String,
    visibilityScope: AnimatedVisibilityScope,
    enter: EnterTransition,
    exit: ExitTransition,
    boundsTransform: BoundsTransform,
): Modifier = Modifier.sharedBounds(
    sharedContentState = rememberSharedContentState(agentHeadKey(agentId)),
    animatedVisibilityScope = visibilityScope,
    enter = enter,
    exit = exit,
    boundsTransform = boundsTransform,
)
