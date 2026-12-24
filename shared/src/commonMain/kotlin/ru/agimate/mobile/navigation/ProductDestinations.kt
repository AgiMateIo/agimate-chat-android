package ru.agimate.mobile.navigation

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.ResizeMode
import androidx.compose.animation.SharedTransitionScope.ResizeMode.Companion.RemeasureToBounds
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.savedstate.read
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.files.isHtmlFile
import ru.agimate.mobile.core.platform.LocalAppConfig
import ru.agimate.mobile.core.platform.LocalBrowserLauncher
import ru.agimate.mobile.core.platform.LocalExternalActions
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.platform.PlatformCapabilities
import ru.agimate.mobile.core.platform.rememberFilePicker
import ru.agimate.mobile.core.platform.rememberPhotoPicker
import ru.agimate.mobile.core.platform.rememberSaveGate
import ru.agimate.mobile.core.ui.AgiBackHandler
import ru.agimate.mobile.core.ui.components.HtmlPreviewOverlay
import ru.agimate.mobile.core.ui.locale.LocalAppLocale
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.views.LocalViewSurfaceHidden
import ru.agimate.mobile.core.views.viewSurfaceHiddenByTransition
import ru.agimate.mobile.data.files.StoredFile
import ru.agimate.mobile.feature.authmethods.AuthMethodsScreen
import ru.agimate.mobile.feature.chat.ChatScreen
import ru.agimate.mobile.feature.chat.ChatViewModel
import ru.agimate.mobile.feature.chat.DrawerSide
import ru.agimate.mobile.feature.chat.MessageActions
import ru.agimate.mobile.feature.chat.plansUrl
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

/**
 * Регистрация всех маршрутов продукта — общая для узкой и широкой раскладок.
 *
 * В узкой [wide] = false и `sharedBounds` передаётся из [NarrowShell]; в широкой
 * `sharedBounds` = null, у чата нет кнопки «назад» и панель переписок выезжает справа.
 */
internal fun NavGraphBuilder.productDestinations(
    navController: NavHostController,
    capabilities: PlatformCapabilities,
    wide: Boolean,
    sharedBounds: SharedChatBounds?,
    onSignOut: () -> Unit,
    onCanNavigateAwayChange: (Boolean) -> Unit,
) {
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

        // Отправка идёт, черновик уже очищен — уход со экрана отменил бы запрос. Флаг живёт
        // здесь, а не в эффекте ниже ветки с файлами: файлы открываются поверх чата и размонтируют
        // эффекты, а отправлять в них можно; сброс — только при настоящем уходе записи из стека.
        val canLeave = state.canNavigateAway
        LaunchedEffect(canLeave) { onCanNavigateAwayChange(canLeave) }
        DisposableEffect(entry) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_DESTROY) onCanNavigateAwayChange(true)
            }
            entry.lifecycle.addObserver(observer)
            onDispose { entry.lifecycle.removeObserver(observer) }
        }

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
        val actions = remember(viewModel, save, capabilities) {
            MessageActions(
                onCopy = viewModel::copyMessage,
                onShare = viewModel::shareMessage,
                onOpenFile = { attachment ->
                    if (capabilities.htmlPreview &&
                        isHtmlFile(attachment.name, attachment.mime)
                    ) {
                        viewModel.openHtmlAttachment(attachment)
                    } else {
                        viewModel.openAttachment(attachment)
                    }
                },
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
        val windowModifier: Modifier = if (sharedBounds != null && sharedAgentId != null) {
            sharedBounds.windowModifier(
                agentId = sharedAgentId,
                visibilityScope = this,
                resizeMode = RemeasureToBounds,
            )
        } else {
            Modifier
        }
        val headerAgentModifier: Modifier = if (sharedBounds != null && sharedAgentId != null) {
            sharedBounds.headModifier(agentId = sharedAgentId, visibilityScope = this)
        } else {
            Modifier
        }

        // Heavyweight-канвасы CEF не участвуют в alpha-анимации Compose: на fade-переходе
        // (contacts↔chat) уходящий чат остался бы непрозрачным поверх нового экрана и ловил бы
        // клики. Пока переход не завершён на видимом состоянии, скрываем поверхности.
        val hideViewSurfaces = viewSurfaceHiddenByTransition()
        CompositionLocalProvider(LocalViewSurfaceHidden provides hideViewSurfaces) {
            ChatScreen(
                state = state,
                fileUrl = viewModel::fileUrl,
                onBack = { if (state.canNavigateAway) navController.popBackStack() },
                showBack = !wide,
                drawerSide = if (wide) DrawerSide.End else DrawerSide.Start,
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
                onCloseHtmlPreview = viewModel::closeHtmlPreview,
                onRetryHtmlPreview = viewModel::retryHtmlPreview,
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
    val capabilities = LocalPlatformCapabilities.current
    val externalActions = LocalExternalActions.current

    LaunchedEffect(viewModel, scope) { viewModel.scope(scope) }

    val save = rememberSaveGate(onDenied = viewModel::onSaveDenied)
    val actions = remember(viewModel, save, capabilities) {
        FileActions(
            onOpen = { file ->
                if (capabilities.htmlPreview && isHtmlFile(file.name, file.mime)) {
                    viewModel.openHtml(file)
                } else {
                    viewModel.open(file)
                }
            },
            onSave = { file -> save { viewModel.save(file) } },
            onShare = viewModel::share,
            onDelete = viewModel::delete,
        )
    }

    // HTML-предпросмотр — слой поверх списка: сам список остаётся смонтированным вместе с
    // прокруткой и поиском, а закрытие возвращает его без перезагрузки.
    Box(modifier = Modifier.fillMaxSize()) {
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

        val preview = state.htmlPreview
        if (preview != null) {
            HtmlPreviewOverlay(
                state = preview,
                onBack = viewModel::closeHtmlPreview,
                onRetry = viewModel::retryHtmlPreview,
                onOpenInBrowser = externalActions::openHtmlInBrowser,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Зачем открыт список файлов: приложить к сообщению или просто посмотреть. */
private enum class FilesMode { Browse, Pick }

private fun optionalArg(name: String) = navArgument(name) {
    type = NavType.StringType
    nullable = true
    defaultValue = null
}

/** Ключи общих элементов списка и чата: по ним строка агента и окно находят друг друга. */
private fun chatWindowKey(agentId: String) = "chat-window:$agentId"
private fun agentHeadKey(agentId: String) = "agent-head:$agentId"

/**
 * Общие границы окна чата и блока «аватар + имя»: их держит [SharedTransitionScope] экрана,
 * а `visibilityScope` приходит из конкретной записи — у списка и чата он свой.
 *
 * Enter/exit идут в том же темпе `AgiMotion.nav`, а не дефолтной spring-анимацией `sharedBounds`,
 * которая длиннее и растягивает весь переход. В списке строка сжимается без деформации контента
 * (`scaleToBounds`), в чате окно перемеряется под анимируемую высоту (`RemeasureToBounds`).
 */
// Построители модификаторов для shared-bounds: им нужен контекст SharedTransitionScope
// и запоминание состояния по ключу, поэтому это не extension на Modifier.
@OptIn(ExperimentalSharedTransitionApi::class)
internal class SharedChatBounds(
    private val sharedScope: SharedTransitionScope,
    private val enter: EnterTransition,
    private val exit: ExitTransition,
    private val boundsTransform: BoundsTransform,
) {
    @Suppress("ModifierFactoryExtensionFunction")
    @Composable
    fun windowModifier(
        agentId: String,
        visibilityScope: AnimatedVisibilityScope,
        resizeMode: ResizeMode,
    ): Modifier = with(sharedScope) {
        Modifier.sharedBounds(
            sharedContentState = rememberSharedContentState(chatWindowKey(agentId)),
            animatedVisibilityScope = visibilityScope,
            enter = enter,
            exit = exit,
            boundsTransform = boundsTransform,
            resizeMode = resizeMode,
        )
    }

    @Suppress("ModifierFactoryExtensionFunction")
    @Composable
    fun headModifier(
        agentId: String,
        visibilityScope: AnimatedVisibilityScope,
    ): Modifier = with(sharedScope) {
        Modifier.sharedBounds(
            sharedContentState = rememberSharedContentState(agentHeadKey(agentId)),
            animatedVisibilityScope = visibilityScope,
            enter = enter,
            exit = exit,
            boundsTransform = boundsTransform,
        )
    }
}
