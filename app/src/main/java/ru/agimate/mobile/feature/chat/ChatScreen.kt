package ru.agimate.mobile.feature.chat

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Window
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import kotlinx.serialization.json.JsonObject
import ru.agimate.mobile.R
import ru.agimate.mobile.core.realtime.RealtimeStatus
import ru.agimate.mobile.core.ui.components.AgentAvatar
import ru.agimate.mobile.core.ui.components.ErrorState
import ru.agimate.mobile.core.ui.components.ImageViewer
import ru.agimate.mobile.core.ui.components.MarkdownText
import ru.agimate.mobile.core.ui.components.RenameDialog
import ru.agimate.mobile.core.ui.components.SecondaryButton
import ru.agimate.mobile.core.ui.components.Skeleton
import ru.agimate.mobile.core.ui.components.ViewerImage
import ru.agimate.mobile.core.ui.format.TimeFormat
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.share.FileNotice
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiMotion
import ru.agimate.mobile.core.ui.theme.AgiShapes
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.ui.theme.backdrop
import ru.agimate.mobile.core.views.AgentViewHost
import ru.agimate.mobile.core.views.ViewCallData
import ru.agimate.mobile.core.views.ViewCsp
import ru.agimate.mobile.core.views.ViewHostContext
import ru.agimate.mobile.core.views.viewHostContext
import ru.agimate.mobile.data.agents.Starter
import ru.agimate.mobile.data.agents.Starters
import ru.agimate.mobile.data.views.ToolCallDescriptor
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.MessageStream
import ru.agimate.mobile.data.webchat.WebchatRepository
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.feature.views.rememberViewLinkOpener

/**
 * Что можно сделать с сообщением и его файлами.
 *
 * Пучком, а не пятью параметрами: экран передаёт их насквозь до каждого пузыря, и врозь они
 * заняли бы половину каждой сигнатуры по дороге.
 */
@Immutable
data class MessageActions(
    val onCopy: (ChatMessage) -> Unit,
    val onShare: (ChatMessage) -> Unit,
    val onOpenFile: (Attachment) -> Unit,
    val onSaveFile: (Attachment) -> Unit,
    val onShareFile: (Attachment) -> Unit,
    /**
     * Картинка не нарисовалась — не действие человека, а сообщение пузыря о себе: подпись живёт
     * пятнадцать минут, и за свежей надо сходить, иначе на месте вложения так и останется скол.
     */
    val onImageFailed: (Attachment) -> Unit,
)

/**
 * Что открыто в просмотрщике: адрес для показа и само вложение — «сохранить» и «поделиться»
 * работают с файлом, а не с картинкой на экране.
 */
private data class OpenImage(val image: ViewerImage, val attachment: Attachment)

/** За сколько элементов до верха ленты просить следующую страницу. */
private const val LOAD_OLDER_THRESHOLD = 4

/** Проявление нового элемента ленты. Короче — и появление уже читается как рывок. */
private const val APPEAR_MS = AgiMotion.nav

@Composable
fun ChatScreen(
    state: ChatUiState,
    fileUrl: (String) -> String,
    onBack: () -> Unit,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttachFile: () -> Unit,
    /** Снять вложение на камеру. `null` — снимать нечем, и предлагать это не нужно. */
    onTakePhoto: (() -> Unit)?,
    onRemoveAttachment: (String) -> Unit,
    onLoadOlder: () -> Unit,
    /** Повторить загрузку переписки после отказа — с экрана ошибки, вместо пустой ленты. */
    onRetryLoad: () -> Unit,
    onReachedBottom: () -> Unit,
    actions: MessageActions,
    /** Открыть страницу тарифов — действие кнопки в блоке ошибки квоты. */
    onOpenPlans: () -> Unit,
    /** Выбор переписки в ящике; сама навигация живёт в [MainGraph]. */
    onSelectSession: (ChatSession) -> Unit,
    /** «Новый чат»: переход на черновик (на открытом черновике — no-op). */
    onNewChat: () -> Unit,
    /** Повтор загрузки списка переписок на неразрешённом входе. */
    onRetrySessions: () -> Unit,
    /** Следующая страница списка переписок в ящике — по кнопке «Загрузить ещё». */
    onLoadMoreSessions: () -> Unit,
    /** Повтор загрузки переписки по пушу без агента. */
    onRetrySessionLoad: () -> Unit,
    onCloseSession: () -> Unit,
    /** Вложения этой переписки — посмотреть. Прикладывать оттуда нечего: смотрят и убирают. */
    onOpenFiles: () -> Unit,
    /** Страницы, которые отдают подключения агента, — отдельным экраном. */
    onOpenViews: (String) -> Unit,
    /** Свои файлы — выбрать вложение. Тот же экран, но без фильтра и с прикреплением по тапу. */
    onPickStored: () -> Unit,
    /** Подсказка пустого чата — отправить её текст обычным сообщением. */
    onStarter: (Starter) -> Unit,
    onHideStarter: (Starter) -> Unit,
    onRename: (RenameTarget) -> Unit,
    onRenameConfirm: (String) -> Unit,
    onRenameDismiss: () -> Unit,
    onExpandView: (ToolCallDescriptor) -> Unit,
    onCollapseView: (String) -> Unit,
    onRetryView: (ToolCallDescriptor) -> Unit,
    onOpenFullScreenView: (String) -> Unit,
    onCallViewTool: suspend (connectionId: String, name: String, arguments: JsonObject) -> JsonObject,
    onViewRendererGone: (String) -> Unit,
) {
    val colors = AgiTheme.colors
    val listState = rememberLazyListState()

    // Группы разворачиваются в карточки: карточка — отдельный элемент перевёрнутого списка.
    val rows = remember(state.items, state.inlineViews, state.agentId) {
        buildChatRows(state.items, state.inlineViews, state.agentId)
    }
    val openLink = rememberViewLinkOpener()
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    val hostContext = viewHostContext(colors, locale)

    val itemCount = rows.size

    // Список перевёрнут: индекс 0 — самое свежее сообщение внизу, конец списка — самое старое сверху.
    //
    // Число элементов заворачивается в rememberUpdatedState, а не отдаётся ключом в remember.
    // `derivedStateOf` пересчитывается только по прочитанным State-объектам, и обычное значение,
    // захваченное замыканием, навсегда осталось бы нулём из первой композиции: «близко к началу»
    // было бы вечно истинным, и чат тянул бы историю страница за страницей на каждое сообщение.
    // Ключ у remember это тоже чинит, но пересоздаёт узел на каждое сообщение — а обновляемое
    // состояние оставляет один и всегда видит текущее число.
    val count by rememberUpdatedState(itemCount)
    val nearOldest by remember {
        derivedStateOf {
            val visible = listState.layoutInfo.visibleItemsInfo
            visible.isNotEmpty() && visible.last().index >= count - LOAD_OLDER_THRESHOLD
        }
    }
    val atBottom by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }

    LaunchedEffect(nearOldest, itemCount) {
        if (nearOldest) onLoadOlder()
    }
    LaunchedEffect(atBottom, itemCount) {
        if (atBottom) onReachedBottom()
    }

    // Своё отправленное сообщение и свежий ответ должны оказаться перед глазами. Но только если
    // человек стоял внизу: тому, кто ушёл читать историю вверх, дёргать ленту нельзя.
    //
    // Заготовка ответа — такой же новый низ ленты, как сообщение, поэтому она тоже в ключах: без
    // этого она появлялась бы за краем экрана и весь смысл заготовки терялся.
    val newestKey = rows.firstOrNull()?.key
    LaunchedEffect(newestKey, state.isRunning) {
        val hasBottom = newestKey != null || state.isRunning
        if (hasBottom && listState.firstVisibleItemIndex <= 2) {
            listState.animateScrollToItem(0)
        }
    }

    // Своя отправка — исключение из правила выше: за низом ленты человек следит сам, но если он
    // только что нажал «отправить», то смотреть ему теперь надо туда, куда легло его сообщение, —
    // даже если он читал историю за десять экранов отсюда.
    //
    // Счётчик, а не флаг в состоянии: подряд отправленные сообщения должны сработать каждое, а
    // повторная отправка упавшего — нет, она ничего не двигает.
    var sent by remember { mutableIntStateOf(0) }
    LaunchedEffect(sent) {
        if (sent > 0) listState.animateScrollToItem(0)
    }

    // Просмотрщик — слой поверх экрана, а не маршрут навигации: подписанный адрес живёт 15 минут,
    // и в back stack он рано или поздно окажется протухшим.
    var viewer by remember { mutableStateOf<OpenImage?>(null) }

    // Ящик — состояние экрана, а не навигации: он живёт поверх чата, и «назад» из него закрывает
    // не экран, а сам ящик. Один обработчик на весь экран: его же расширит отмена отправки.
    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = drawerOpen) { drawerOpen = false }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .backdrop()
                // Объединение, а не imePadding с navigationBarsPadding под ним: клавиатура
                // рисуется поверх навигационной панели, и её вставка панель уже включает.
                // Два отступа подряд давали лишнюю полосу фона между клавиатурой и полем ввода.
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
        ) {
            ChatHeader(
                state = state,
                drawerOpen = drawerOpen,
                onBack = onBack,
                onToggleDrawer = { drawerOpen = !drawerOpen },
                onNewChat = onNewChat,
                onCloseSession = onCloseSession,
                onOpenFiles = onOpenFiles,
                onOpenViews = onOpenViews,
                onRename = onRename,
            )

            // Полоска забирает высоту у ленты, и появлением встык она сдвигает всё содержимое
            // рывком. Раскрытие показывает, что подвинулось и почему.
            AnimatedVisibility(
                visible = state.realtime == RealtimeStatus.Disconnected,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Text(
                    text = stringResource(R.string.chat_realtime_lost),
                    style = AgiTheme.typography.caption,
                    color = colors.textSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceMuted)
                        .padding(horizontal = AgiTheme.spacing.screen, vertical = AgiTheme.spacing.sm),
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                when {
                    state.resolvingSessions -> SessionsLoading()

                    state.entryError != null -> ErrorState(
                        message = state.entryError.resolve(),
                        onRetry = onRetrySessions,
                    )

                    state.loading -> ChatSkeleton()

                    // Порядок веток важнее, чем кажется: без этой человек с оборвавшейся связью
                    // видел приглашение написать первое сообщение в переписку, где их сотни, —
                    // то есть решал, что всё стёрлось.
                    state.error != null && state.items.isEmpty() -> ErrorState(
                        message = state.error.resolve(),
                        onRetry = onRetryLoad,
                    )

                    state.items.isEmpty() -> EmptyChatHint(
                        agentName = state.agentName,
                        starters = state.visibleStarters,
                        pending = state.startersPending,
                        startersEnabled = state.canSendStarter,
                        onStarter = onStarter,
                        onHideStarter = onHideStarter,
                    )

                    else -> LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            horizontal = AgiTheme.spacing.screen,
                            vertical = AgiTheme.spacing.md,
                        ),
                        // Выравнивание к низу, а не просто отступ между элементами.
                        // reverseLayout переворачивает порядок, но не аррангемент: голый
                        // spacedBy пакует к верху, и короткая переписка висела бы под шапкой,
                        // оторванная от поля ввода. Хуже того, якорь прокрутки у перевёрнутого
                        // списка держится за низ — при появлении клавиатуры лента ехала за ней,
                        // а аррангемент тут же тянул её обратно вверх.
                        verticalArrangement = Arrangement.spacedBy(
                            AgiTheme.spacing.sm,
                            Alignment.Bottom,
                        ),
                    ) {
                        // Заготовка объявлена первой: список перевёрнут, и первый элемент — самый низ.
                        //
                        // Уходит без затухания: место она освобождает ровно под пузырь ответа, и
                        // гаснущая копия оставалась бы поверх него — вместо замены вышло бы мигание.
                        if (state.isRunning) {
                            item(key = "typing") {
                                TypingBubble(
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = tween(APPEAR_MS, easing = AgiMotion.arriveEasing),
                                        fadeOutSpec = null,
                                    ),
                                )
                            }
                        }

                        chatItems(
                            rows = rows,
                            state = state,
                            fileUrl = fileUrl,
                            actions = actions,
                            onOpenPlans = onOpenPlans,
                            onOpenImage = { viewer = it },
                            hostContext = hostContext,
                            openLink = openLink,
                            onExpandView = onExpandView,
                            onCollapseView = onCollapseView,
                            onRetryView = onRetryView,
                            onOpenFullScreenView = onOpenFullScreenView,
                            onCallViewTool = onCallViewTool,
                            onViewRendererGone = onViewRendererGone,
                        )

                        if (state.loadingOlder) {
                            item(key = "older-loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(AgiTheme.spacing.md),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.textTertiary,
                                    )
                                }
                            }
                        } else if (state.olderError != null) {
                            // Там же, где крутился спиннер: верх ленты — то самое место, куда
                            // человек смотрит, не дождавшись продолжения истории. Само оно не
                            // повторится, поэтому здесь единственная кнопка, которая это делает.
                            item(key = "older-error") {
                                OlderPageError(
                                    message = state.olderError.resolve(),
                                    onRetry = onLoadOlder,
                                )
                            }
                        }
                    }
                }

            }

            // Пока вход не разрешён, писать некуда: черновик и переписка ещё не выбраны.
            if (!state.resolvingSessions && state.entryError == null) {
                Composer(
                    state = state,
                    onInputChange = onInputChange,
                    onSend = { onSend(); sent++ },
                    onStop = onStop,
                    onAttachFile = onAttachFile,
                    onTakePhoto = onTakePhoto,
                    onPickStored = onPickStored,
                    onRemoveAttachment = onRemoveAttachment,
                )
            }
        }

        SessionsDrawer(
            open = drawerOpen,
            sessionsState = state.sessions,
            agentKnown = state.agentKnown,
            sessionLoadError = state.sessionLoadError,
            activeSessionId = state.activeSessionId,
            drafts = state.drafts,
            canNavigate = state.canNavigateAway,
            onClose = { drawerOpen = false },
            onSelect = { id ->
                drawerOpen = false
                state.sessions.sessions.firstOrNull { it.sessionId == id }?.let(onSelectSession)
            },
            onLoadMore = onLoadMoreSessions,
            onRetrySessions = onRetrySessions,
            onRetrySessionLoad = onRetrySessionLoad,
        )

        viewer?.let { open ->
            ImageViewer(
                image = open.image,
                onSave = { actions.onSaveFile(open.attachment) },
                onShare = { actions.onShareFile(open.attachment) },
                onClose = { viewer = null },
                // Полоска чата осталась под слоем просмотрщика: свой ответ ему нужен свой.
                status = state.fileNotice?.text?.resolve(),
            )
        }
    }

    state.renaming?.let { target ->
        RenameDialog(
            key = target.name,
            title = stringResource(
                when (target) {
                    RenameTarget.AGENT -> R.string.chat_rename_agent_title
                    RenameTarget.SESSION -> R.string.sessions_rename_title
                }
            ),
            initial = when (target) {
                RenameTarget.AGENT -> state.agentName
                RenameTarget.SESSION -> state.sessionTitle.orEmpty()
            },
            maxLength = WebchatRepository.TITLE_MAX_LENGTH.takeIf { target == RenameTarget.SESSION },
            busy = state.renameBusy,
            error = state.renameError?.resolve(),
            onConfirm = onRenameConfirm,
            onDismiss = onRenameDismiss,
        )
    }
}

private fun LazyListScope.chatItems(
    rows: List<ChatRow>,
    state: ChatUiState,
    fileUrl: (String) -> String,
    actions: MessageActions,
    onOpenPlans: () -> Unit,
    onOpenImage: (OpenImage) -> Unit,
    hostContext: ViewHostContext,
    openLink: (Uri) -> String?,
    onExpandView: (ToolCallDescriptor) -> Unit,
    onCollapseView: (String) -> Unit,
    onRetryView: (ToolCallDescriptor) -> Unit,
    onOpenFullScreenView: (String) -> Unit,
    onCallViewTool: suspend (connectionId: String, name: String, arguments: JsonObject) -> JsonObject,
    onViewRendererGone: (String) -> Unit,
) {
    items(count = rows.size, key = { rows[it].key }) { index ->
        // Соседи уезжают на новые места пружиной, а не телепортом. Проявление — только самому
        // нижнему элементу: это и есть только что пришедшее сообщение. Подгруженная страница
        // истории для списка такая же вставка, и с проявлением у всех лента мигала бы на каждом
        // листании вверх. Появление отдано tween'у: пружина на коротком пути выглядит вялой.
        val appear = Modifier.animateItem(
            fadeInSpec = if (index == 0) tween(APPEAR_MS, easing = AgiMotion.arriveEasing) else null,
        )

        when (val row = rows[index]) {
            is ChatRow.Message -> when (val item = row.item) {
                is ChatItem.Bubble -> MessageBubble(
                    message = item.message,
                    fileUrl = fileUrl,
                    actions = actions,
                    onOpenPlans = onOpenPlans,
                    onOpenImage = onOpenImage,
                    modifier = appear,
                )

                is ChatItem.ProgressGroup -> ProgressGroupRow(item, modifier = appear)

                is ChatItem.DaySeparator -> DaySeparatorRow(item.label, modifier = appear)
            }

            is ChatRow.Card -> {
                val agentId = state.agentId ?: return@items
                val card = state.inlineViews.cards[row.ref.toolCallId]
                val phase = card?.phase ?: InlineViewPhase.Collapsed
                InlineViewCard(
                    ref = row.ref,
                    state = card,
                    hostContext = hostContext,
                    background = AgiTheme.colors.background,
                    onToggle = {
                        if (phase == InlineViewPhase.Collapsed) {
                            onExpandView(row.ref.descriptor)
                        } else {
                            onCollapseView(row.ref.toolCallId)
                        }
                    },
                    onFullScreen = { onOpenFullScreenView(row.ref.toolCallId) },
                    onRetry = { onRetryView(row.ref.descriptor) },
                    onCallTool = { name, arguments ->
                        onCallViewTool(
                            checkNotNull(row.ref.descriptor.connectionId),
                            name,
                            arguments,
                        )
                    },
                    onOpenLink = openLink,
                    onRendererGone = { onViewRendererGone(row.ref.toolCallId) },
                    modifier = appear,
                )
            }
        }
    }
}

/**
 * Свёрнутая карточка-триггер и её раскрытый кадр.
 *
 * До тапа здесь нет ни данных вызова, ни страницы. Раскрытие — два параллельных запроса в
 * контроллере; пока они едут, место держит заглушка не ниже 320 dp, чтобы лента не прыгала.
 * Свёрнутая карточка остаётся на месте и стоит одну строку.
 */
@Composable
private fun InlineViewCard(
    ref: InlineCardRef,
    state: InlineCardState?,
    hostContext: ViewHostContext,
    background: Color,
    onToggle: () -> Unit,
    onFullScreen: () -> Unit,
    onRetry: () -> Unit,
    onCallTool: suspend (String, JsonObject) -> JsonObject,
    onOpenLink: (Uri) -> String?,
    onRendererGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val phase = state?.phase ?: InlineViewPhase.Collapsed
    val expanded = phase != InlineViewPhase.Collapsed
    val screenHeight = LocalConfiguration.current.screenHeightDp
    var height by remember(ref.toolCallId, state?.revision) {
        mutableIntStateOf(INLINE_VIEW_MIN_DP)
    }
    val shape = AgiTheme.shapes.card

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, colors.hairline, shape)
            .background(colors.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Window,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(AgiTheme.spacing.sm))
            Text(
                text = ref.descriptor.name,
                style = AgiTheme.typography.action,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    if (expanded) R.string.chat_view_hide else R.string.chat_view_show,
                ),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
            )
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
            // Полный экран доступен и из свёрнутой карточки: он сам загружает вызов и страницу,
            // а карточка под ним остаётся свёрнутой.
            IconButton(onClick = onFullScreen) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = stringResource(R.string.chat_view_full_screen),
                    tint = colors.textTertiary,
                )
            }
        }

        if (expanded) {
            when (phase) {
                InlineViewPhase.Loading -> ViewCardPlaceholder(stringResource(R.string.views_loading))
                is InlineViewPhase.AwaitingResult ->
                    ViewCardPlaceholder(stringResource(R.string.chat_view_waiting))
                is InlineViewPhase.Ready -> key(state?.revision ?: 0) {
                    AgentViewHost(
                        content = phase.content.html,
                        policy = ViewCsp.policy(phase.content.externalDomains),
                        hostContext = hostContext,
                        background = background,
                        onCallTool = onCallTool,
                        onOpenLink = onOpenLink,
                        onRendererGone = onRendererGone,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(height.dp),
                        toolCall = ViewCallData(phase.call.input, phase.call.result),
                        onResize = { requested ->
                            height = clampInlineViewHeight(requested, screenHeight)
                        },
                    )
                }
                is InlineViewPhase.Failed -> ViewCardMessage(
                    message = phase.message.resolve(),
                    retry = stringResource(R.string.action_retry),
                    onRetry = onRetry,
                )
                InlineViewPhase.Unavailable -> ViewCardMessage(
                    message = stringResource(R.string.chat_view_unavailable),
                    retry = null,
                    onRetry = null,
                )
                InlineViewPhase.Collapsed -> Unit
            }
        }
    }
}

@Composable
private fun ViewCardPlaceholder(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = INLINE_VIEW_MIN_DP.dp)
            .padding(AgiTheme.spacing.md),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = AgiTheme.colors.textTertiary,
            )
            Spacer(Modifier.height(AgiTheme.spacing.sm))
            Text(
                text = text,
                style = AgiTheme.typography.caption,
                color = AgiTheme.colors.textTertiary,
            )
        }
    }
}

@Composable
private fun ViewCardMessage(message: String, retry: String?, onRetry: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = INLINE_VIEW_MIN_DP.dp)
            .padding(AgiTheme.spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            style = AgiTheme.typography.caption,
            color = AgiTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (retry != null && onRetry != null) {
            Spacer(Modifier.height(AgiTheme.spacing.sm))
            SecondaryButton(
                text = retry,
                onClick = onRetry,
                modifier = Modifier.widthIn(max = 200.dp),
            )
        }
    }
}

/** Неразрешённый вход: ждём первую страницу списка, из которой правило выберет разговор. */
@Composable
private fun SessionsLoading() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.sessions_loading),
            style = AgiTheme.typography.secondary,
            color = AgiTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun ChatHeader(
    state: ChatUiState,
    drawerOpen: Boolean,
    onBack: () -> Unit,
    onToggleDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onCloseSession: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenViews: (String) -> Unit,
    onRename: (RenameTarget) -> Unit,
) {
    val colors = AgiTheme.colors
    var menuOpen by remember { mutableStateOf(false) }

    val closedAt = state.closedAt
    val baseTitle = state.sessionTitle ?: stringResource(R.string.sessions_untitled)
    val closedSuffix = if (state.closed && closedAt != null) {
        " · " + stringResource(R.string.chat_header_closed, TimeFormat.shortDateTime(closedAt))
    } else {
        ""
    }
    val canRenameSession = !state.isDraft && !state.sending && !state.closing && !state.closed
    val closeEnabled = !state.sending && !state.closing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(64.dp)
            .padding(horizontal = AgiTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clickable(enabled = !state.sending, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.action_back),
                tint = if (state.sending) colors.textTertiary else colors.textPrimary,
            )
        }

        AgentAvatar(
            name = state.agentName,
            size = 32.dp,
            dimmed = !state.agentEnabled,
            cornerRadius = 8.dp,
        )

        Spacer(Modifier.width(AgiTheme.spacing.md))

        // Нажатие на шапку — переименовать переписку: заголовок живёт здесь же, второй строкой.
        // У черновика и закрытой переписки переименовывать нечего, и жест остаётся обычным.
        val renameModifier = if (canRenameSession) {
            // Без подписи TalkBack сказал бы только «кнопка» — непонятно, что она делает.
            Modifier.clickable(
                onClickLabel = stringResource(R.string.chat_rename_session_action),
            ) { onRename(RenameTarget.SESSION) }
        } else {
            Modifier
        }
        Column(modifier = Modifier.weight(1f).then(renameModifier)) {
            Text(
                text = state.agentName,
                style = AgiTheme.typography.secondary.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Работа, закрытость и выключенный агент больше не отнимают у шапки название
            // переписки: им хватает индикатора, бейджа и плашки композера.
            Text(
                text = baseTitle + closedSuffix,
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clickable { menuOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Menu,
                    contentDescription = stringResource(R.string.chat_menu),
                    tint = colors.textPrimary,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.chat_menu_new_session),
                            style = AgiTheme.typography.body,
                        )
                    },
                    // Без агента черновик нечем адресовать; на открытом черновике пункт
                    // остаётся видимым, но ничего не делает.
                    enabled = !state.sending && state.agentKnown,
                    onClick = {
                        menuOpen = false
                        if (!state.isDraft) onNewChat()
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.chat_menu_sessions),
                            style = AgiTheme.typography.body,
                        )
                    },
                    trailingIcon = if (drawerOpen) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = colors.accent,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        menuOpen = false
                        onToggleDrawer()
                    },
                )
                // У черновика остальных действий нет: файлов и вью у него ещё не существует.
                if (state.activeSessionId != null) {
                    MenuDivider()
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.sessions_rename),
                                style = AgiTheme.typography.body,
                            )
                        },
                        enabled = !state.sending && !state.closing,
                        onClick = { menuOpen = false; onRename(RenameTarget.SESSION) },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.chat_menu_files),
                                style = AgiTheme.typography.body,
                            )
                        },
                        onClick = { menuOpen = false; onOpenFiles() },
                    )
                    // Только у известного агента: у переписки, открытой по пушу без id, вью
                    // спросить не у кого.
                    val agentId = state.agentId
                    if (agentId != null) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.chat_menu_views),
                                    style = AgiTheme.typography.body,
                                )
                            },
                            onClick = { menuOpen = false; onOpenViews(agentId) },
                        )
                    }
                    if (state.agentKnown) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.chat_menu_rename_agent),
                                    style = AgiTheme.typography.body,
                                )
                            },
                            onClick = { menuOpen = false; onRename(RenameTarget.AGENT) },
                        )
                    }
                    if (!state.closed) {
                        MenuDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.chat_menu_close_session),
                                    style = AgiTheme.typography.body,
                                    color = if (closeEnabled) colors.danger else colors.textTertiary,
                                )
                            },
                            enabled = closeEnabled,
                            onClick = { menuOpen = false; onCloseSession() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = AgiTheme.spacing.xs),
        color = AgiTheme.colors.hairline,
    )
}

@Composable
private fun MessageBubble(
    message: ChatMessage,
    fileUrl: (String) -> String,
    actions: MessageActions,
    onOpenPlans: () -> Unit,
    onOpenImage: (OpenImage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val own = message.isOwn
    val isError = message.stream == MessageStream.ERROR
    val text = message.text
    val hasText = !text.isNullOrBlank()
    // Известную ошибку показываем сами; неизвестный код или старый бэкенд — серверным текстом.
    val errorContent = if (isError) message.error?.content() else null
    var menuOpen by remember { mutableStateOf(false) }

    val background = when {
        isError -> colors.danger.copy(alpha = 0.10f)
        own -> colors.bubbleOwn
        else -> colors.bubbleAgent
    }
    val textColor = when {
        isError -> colors.danger
        own -> colors.bubbleOwnText
        else -> colors.bubbleAgentText
    }
    val shape = bubbleShape(own && !isError)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (own && !isError) Arrangement.End else Arrangement.Start,
    ) {
        // Box — якорь меню: оно должно выйти у пузыря, а не у края экрана.
        Box {
            Column(
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .background(background, shape)
                    .then(
                        when {
                            isError -> Modifier.border(
                                1.dp,
                                colors.danger.copy(alpha = 0.30f),
                                shape,
                            )
                            own -> Modifier
                            else -> Modifier.border(1.dp, colors.hairline, shape)
                        }
                    )
                    // Долгое нажатие — только у сообщения с текстом: пузырь из одного вложения весь
                    // и есть вложение, и меню там своё, файловое.
                    .then(
                        if (hasText) Modifier.combinedClickable(
                            onClick = {},
                            onLongClick = { menuOpen = true },
                        ) else Modifier
                    )
                    .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm)
                    .alpha(if (message.pending) 0.6f else 1f),
            ) {
                message.attachments.forEach { attachment ->
                    AttachmentView(
                        attachment = attachment,
                        fileUrl = fileUrl,
                        actions = actions,
                        onOpenImage = onOpenImage,
                    )
                    Spacer(Modifier.height(AgiTheme.spacing.xs))
                }

                if (errorContent != null) {
                    MessageErrorBlock(content = errorContent, onOpenPlans = onOpenPlans)
                } else if (!text.isNullOrBlank()) {
                    if (own || isError) {
                        Text(text = text, style = AgiTheme.typography.body, color = textColor)
                    } else {
                        // Ответ агента — markdown: списки, жирный, код, ссылки, таблицы.
                        MarkdownText(content = text, textColor = textColor, modifier = Modifier)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (message.pending) {
                            stringResource(R.string.chat_message_sending)
                        } else {
                            TimeFormat.messageStamp(message.createdAt)
                        },
                        style = if (isError) {
                            AgiTheme.typography.caption.copy(fontSize = 10.sp)
                        } else {
                            AgiTheme.typography.caption
                        },
                        color = if (isError) {
                            colors.danger.copy(alpha = 0.70f)
                        } else {
                            colors.textTertiary
                        },
                    )
                }
            }

            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.action_share),
                            style = AgiTheme.typography.body,
                        )
                    },
                    onClick = { menuOpen = false; actions.onShare(message) },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.action_copy),
                            style = AgiTheme.typography.body,
                        )
                    },
                    onClick = { menuOpen = false; actions.onCopy(message) },
                )
            }
        }
    }
}

/** Радиус — панельная роль темы; срезанный угол показывает, с чьей стороны пузырь. */
private val bubbleRadius = AgiShapes.bubbleRadius
private val bubbleTail = 4.dp

private fun bubbleShape(own: Boolean) = if (own) {
    RoundedCornerShape(bubbleRadius, bubbleRadius, bubbleTail, bubbleRadius)
} else {
    RoundedCornerShape(bubbleRadius, bubbleRadius, bubbleRadius, bubbleTail)
}

/**
 * Место под картинку.
 *
 * Ширина одна на все картинки, высота считается из пропорции и подрезается: очень длинный кадр
 * иначе занял бы экран целиком, а очень широкий выродился бы в полоску.
 */
private val IMAGE_WIDTH = 240.dp
private val IMAGE_MIN_HEIGHT = 120.dp
private val IMAGE_MAX_HEIGHT = 320.dp

/** Пока пропорция неизвестна — альбомная: так снято большинство того, что присылают. */
private const val DEFAULT_IMAGE_RATIO = 4f / 3f

/**
 * Пропорции картинок, узнанные при загрузке.
 *
 * Размеров вложения сервер не отдаёт — их нет ни в ответе, ни в хранимых `parts`, — поэтому до
 * первой загрузки высота картинки неизвестна и место под неё резервируется наугад. Дальше
 * пропорция известна, и при возврате в переписку или прокрутке назад лента уже не дёргается.
 *
 * Кеш живёт в процессе и ограничен: картинок за сеанс немного, но расти без предела он не должен.
 * Настоящее лечение — размеры в контракте; тогда этот объект исчезнет.
 */
private object ImageRatios {

    private const val MAX = 128

    private val ratios = object : LinkedHashMap<String, Float>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>) = size > MAX
    }

    operator fun get(fileId: String?): Float? =
        fileId?.let { synchronized(ratios) { ratios[it] } }

    operator fun set(fileId: String?, ratio: Float) {
        fileId ?: return
        synchronized(ratios) { ratios[fileId] = ratio }
    }
}

/**
 * Вложение в пузыре.
 *
 * Картинку открывает тап — просмотрщиком; у файла открывать нечем, и тап показывает, что с ним
 * вообще можно сделать. Долгое нажатие в обоих случаях приводит к одному и тому же меню: это
 * привычный жест, и искать его отдельно для картинок человек не должен.
 */
@Composable
private fun AttachmentView(
    attachment: Attachment,
    fileUrl: (String) -> String,
    actions: MessageActions,
    onOpenImage: (OpenImage) -> Unit,
) {
    val colors = AgiTheme.colors
    val url = attachment.url?.let(fileUrl)
    var menuOpen by remember { mutableStateOf(false) }

    // Пропорцию помним между композициями: место под картинку резервируется до загрузки, и
    // приехавшая картинка не двигает ленту. Первый раз пропорция неизвестна — тогда одна правка
    // высоты на месте, без анимации.
    var ratio by remember(attachment.fileId) {
        mutableFloatStateOf(ImageRatios[attachment.fileId] ?: DEFAULT_IMAGE_RATIO)
    }
    val reserved = (IMAGE_WIDTH / ratio).coerceIn(IMAGE_MIN_HEIGHT, IMAGE_MAX_HEIGHT)

    // Размер запроса привязан к самой большой возможной рамке, а не к текущей. Иначе первый показ
    // декодировал бы картинку под рамку, посчитанную по угаданной пропорции: узнав настоящую,
    // рамка вырастала, а декодированная под старую картинка так и оставалась меньше неё — при
    // следующем заходе та же картинка занимала рамку целиком, и это выглядело как две разные.
    val platform = LocalPlatformContext.current
    val density = LocalDensity.current
    val request = remember(url, platform, density) {
        ImageRequest.Builder(platform)
            .data(url)
            .size(
                width = with(density) { IMAGE_WIDTH.roundToPx() },
                height = with(density) { IMAGE_MAX_HEIGHT.roundToPx() },
            )
            .build()
    }

    Box {
        if (attachment.isImage && url != null) {
            SubcomposeAsyncImage(
                model = request,
                contentDescription = attachment.name,
                contentScale = ContentScale.Fit,
                loading = {
                    Skeleton(
                        modifier = Modifier.fillMaxWidth(),
                        height = reserved,
                        shape = AgiTheme.shapes.card,
                    )
                },
                // Без своей рамки протухшая ссылка схлопывала пузырь в ноль — то же дёрганье,
                // только в обратную сторону.
                error = {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BrokenImage,
                            contentDescription = stringResource(R.string.viewer_load_failed),
                            tint = colors.textTertiary,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                },
                onError = { actions.onImageFailed(attachment) },
                onSuccess = { state ->
                    val measured = state.painter.intrinsicSize
                    if (measured.isSpecified && measured.width > 0f && measured.height > 0f) {
                        val actual = measured.width / measured.height
                        ImageRatios[attachment.fileId] = actual
                        ratio = actual
                    }
                },
                modifier = Modifier
                    .size(width = IMAGE_WIDTH, height = reserved)
                    .background(colors.surfaceMuted, AgiTheme.shapes.card)
                    // Адрес берётся в момент тапа: подпись живёт 15 минут, и запоминать её заранее
                    // значит открыть просмотр по протухшей ссылке.
                    .combinedClickable(
                        onClick = {
                            onOpenImage(OpenImage(ViewerImage(url, attachment.name), attachment))
                        },
                        onLongClick = { menuOpen = true },
                    ),
            )
        } else {
            Row(
                modifier = Modifier
                    .background(colors.surfaceMuted, AgiTheme.shapes.control)
                    .combinedClickable(
                        onClick = { menuOpen = true },
                        onLongClick = { menuOpen = true },
                    )
                    .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.AttachFile,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(AgiTheme.spacing.sm))
                Text(
                    text = attachment.name ?: stringResource(R.string.chat_attachment_generic),
                    style = AgiTheme.typography.secondary,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            // У картинки «открыть» — это просмотрщик по тапу, и второй раз тем же словом про
            // чужое приложение говорить незачем.
            if (!attachment.isImage) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.action_open),
                            style = AgiTheme.typography.body,
                        )
                    },
                    onClick = { menuOpen = false; actions.onOpenFile(attachment) },
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.action_save),
                        style = AgiTheme.typography.body,
                    )
                },
                onClick = { menuOpen = false; actions.onSaveFile(attachment) },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.action_share),
                        style = AgiTheme.typography.body,
                    )
                },
                onClick = { menuOpen = false; actions.onShareFile(attachment) },
            )
        }
    }
}

/**
 * Свёрнутые шаги работы. По тапу разворачиваются: человек должен видеть, чем агент занимался, но
 * лента не должна превращаться в лог.
 */
@Composable
private fun ProgressGroupRow(group: ChatItem.ProgressGroup, modifier: Modifier = Modifier) {
    val colors = AgiTheme.colors
    var expanded by remember(group.key) { mutableStateOf(false) }
    val last = group.lines.lastOrNull()?.text.orEmpty()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            // Свёрнутая строка и десяток развёрнутых различаются в высоте кратно: без анимации тап
            // подбрасывает всю ленту выше группы.
            .animateContentSize()
            .padding(vertical = AgiTheme.spacing.xs),
    ) {
        if (expanded) {
            group.lines.forEach { line ->
                Text(
                    text = "· ${line.text.orEmpty()}",
                    style = AgiTheme.typography.caption,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(vertical = 1.dp),
                )
            }
        } else {
            Text(
                text = if (group.lines.size > 1) {
                    val more = group.lines.size - 1
                    pluralStringResource(R.plurals.chat_progress_more, more, last, more)
                } else {
                    last
                },
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DaySeparatorRow(label: UiText, modifier: Modifier = Modifier) {
    Text(
        text = label.resolve(),
        style = AgiTheme.typography.caption,
        color = AgiTheme.colors.textTertiary,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = AgiTheme.spacing.sm),
        textAlign = TextAlign.Center,
    )
}

/**
 * Заготовка ответа — пузырь агента с точками, стоящий там, где вырастет сам ответ.
 *
 * Ответ приходит одним куском: сервер стримит только промежуточные шаги, а готовый текст публикует
 * целиком. Без заготовки полотно возникало бы на пустом месте; с ней приход ответа читается как
 * замена уже стоящего элемента, а не как рывок.
 *
 * Только точки, без текста: чем агент занят, сказано строкой progress-группы прямо над заготовкой —
 * там же, откуда этот текст брала прежняя полоска над полем ввода.
 */
@Composable
private fun TypingBubble(modifier: Modifier = Modifier) {
    val colors = AgiTheme.colors
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Row(
            modifier = Modifier
                .background(colors.bubbleAgent, bubbleShape(false))
                .border(1.dp, colors.hairline, bubbleShape(false))
                .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TypingDots()
        }
    }
}

/** Три точки, гаснущие по очереди: то же спокойное дыхание, что у скелетонов. */
@Composable
private fun TypingDots(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "typing")
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { index ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 0.9f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = AgiTheme.motion.flight,
                        delayMillis = index * 160,
                        easing = AgiTheme.motion.standard,
                    ),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "typing-dot-$index",
            )
            val opacity = if (AgiTheme.reducedMotion) 0.6f else alpha
            if (index > 0) Spacer(Modifier.width(AgiTheme.spacing.xs))
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(AgiTheme.colors.textTertiary.copy(alpha = opacity), AgiTheme.shapes.pill)
            )
        }
    }
}

/**
 * Верх ленты, когда история дальше не дотянулась.
 *
 * Строкой, а не экраном: то, что уже загружено, человек читает и дальше — не хватает только
 * продолжения, и говорить об этом надо ровно там, где оно должно было появиться.
 */
@Composable
private fun OlderPageError(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(AgiTheme.spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = AgiTheme.typography.caption,
            color = AgiTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(AgiTheme.spacing.sm))
        SecondaryButton(
            text = stringResource(R.string.action_retry),
            onClick = onRetry,
        )
    }
}

/**
 * Пустая переписка. Приветствие агента — не реплика: пузырём оно не рисуется и в историю не
 * попадает. Без него остаётся общее приглашение написать.
 *
 * Прокрутка — потому что приветствие бывает до тысячи знаков, а подсказок до десятка своих плюс
 * навыков: с клавиатурой на экране всё это в высоту не влезает.
 */
@Composable
private fun EmptyChatHint(
    agentName: String,
    starters: Starters?,
    /** Подсказки в пути: только аватар, чтобы общее приглашение не мелькнуло перед приветствием. */
    pending: Boolean,
    /** Писать нельзя — закрыта переписка или выключен агент: подсказки нажать некуда. */
    startersEnabled: Boolean,
    onStarter: (Starter) -> Unit,
    onHideStarter: (Starter) -> Unit,
) {
    val colors = AgiTheme.colors
    val greeting = starters?.greeting
    val items = starters?.items.orEmpty().takeIf { startersEnabled }.orEmpty()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AgiTheme.spacing.xl, vertical = AgiTheme.spacing.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AgentAvatar(name = agentName, size = 64.dp)
        if (pending) return@Column
        Spacer(Modifier.height(AgiTheme.spacing.lg))
        if (greeting != null) {
            Text(
                text = greeting,
                style = AgiTheme.typography.body,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
        } else {
            Text(
                text = stringResource(R.string.chat_empty_title),
                style = AgiTheme.typography.subtitle,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(AgiTheme.spacing.sm))
            Text(
                text = stringResource(R.string.chat_empty_description),
                style = AgiTheme.typography.secondary,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        if (items.isNotEmpty()) {
            Spacer(Modifier.height(AgiTheme.spacing.lg))
            StarterPager(items = items, onStarter = onStarter, onHideStarter = onHideStarter)
        }
    }
}

/**
 * Подсказки — страницами по [STARTERS_PER_PAGE], листаются вбок. Своих у агента до десяти, да ещё
 * навыков: столбиком они выталкивали приветствие за верх экрана. Край следующей страницы
 * выглядывает, а точки под ней говорят, сколько их, — кнопка «ещё» при этом не нужна.
 */
@Composable
private fun StarterPager(
    items: List<Starter>,
    onStarter: (Starter) -> Unit,
    onHideStarter: (Starter) -> Unit,
) {
    val pages = items.chunked(STARTERS_PER_PAGE)
    val pagerState = rememberPagerState { pages.size }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(
            state = pagerState,
            // Одна страница — листать нечего, и выглядывать нечему.
            contentPadding = PaddingValues(end = if (pages.size > 1) STARTER_PEEK else 0.dp),
            pageSpacing = AgiTheme.spacing.sm,
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            Column(verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.sm)) {
                pages.getOrNull(page).orEmpty().forEach { starter ->
                    key(starter.key) {
                        StarterChip(
                            starter = starter,
                            onClick = { onStarter(starter) },
                            onHide = { onHideStarter(starter) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        if (pages.size > 1) {
            Spacer(Modifier.height(AgiTheme.spacing.md))
            PageDots(count = pages.size, current = pagerState.currentPage)
        }
    }
}

@Composable
private fun PageDots(count: Int, current: Int) {
    val colors = AgiTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(AgiTheme.spacing.xs)) {
        repeat(count) { index ->
            Box(
                Modifier
                    .size(6.dp)
                    .background(
                        if (index == current) colors.textSecondary else colors.hairline,
                        CircleShape,
                    )
            )
        }
    }
}

private const val STARTERS_PER_PAGE = 3
private val STARTER_PEEK = 32.dp

/**
 * Подсказка показывается целиком, без многоточия: подсказки навыков из каталога пишут чужие люди, а
 * уходят они от имени человека — он должен видеть, что отправит. Сервер держит их в одну строку до
 * 150 знаков, так что больше двух-трёх строк чип не займёт.
 */
@Composable
private fun StarterChip(
    starter: Starter,
    onClick: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    var menuOpen by remember { mutableStateOf(false) }
    val shape = AgiShapes.bubble
    Box(modifier) {
        Text(
            text = starter.text,
            style = AgiTheme.typography.body,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surface, shape)
                .border(1.dp, colors.hairline, shape)
                .combinedClickable(
                    onClick = onClick,
                    // Скрыть можно только подсказку навыка — свою агент правит списком.
                    onLongClick = if (starter.hideable) ({ menuOpen = true }) else null,
                )
                .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.chat_starter_hide),
                        style = AgiTheme.typography.body,
                    )
                },
                onClick = { menuOpen = false; onHide() },
            )
        }
    }
}

@Composable
private fun Composer(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttachFile: () -> Unit,
    onTakePhoto: (() -> Unit)?,
    onPickStored: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
) {
    val colors = AgiTheme.colors
    val blocked = state.composerBlockedReason

    // Пока полоска уезжает, ошибки в состоянии уже нет, и текст ей нужен последний показанный —
    // иначе схлопывание шло бы по пустой строке.
    var lastError by remember { mutableStateOf<UiText?>(null) }
    LaunchedEffect(state.sendError) {
        state.sendError?.let { lastError = it }
    }

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        AnimatedVisibility(
            visible = state.sendError != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Text(
                text = lastError?.resolve().orEmpty(),
                style = AgiTheme.typography.caption,
                color = colors.danger,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.dangerQuiet)
                    .padding(horizontal = AgiTheme.spacing.screen, vertical = AgiTheme.spacing.sm),
            )
        }

        // Ответ на «сохранить» и «поделиться». Отдельно от полоски ошибки отправки: у той свой
        // повод и своя судьба — она ждёт, пока человек снова возьмётся за поле ввода.
        var lastNotice by remember { mutableStateOf<FileNotice?>(null) }
        LaunchedEffect(state.fileNotice) {
            state.fileNotice?.let { lastNotice = it }
        }

        AnimatedVisibility(
            visible = state.fileNotice != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            val failed = lastNotice?.failed == true
            Text(
                text = lastNotice?.text?.resolve().orEmpty(),
                style = AgiTheme.typography.caption,
                color = if (failed) colors.danger else colors.textSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (failed) colors.dangerQuiet else colors.surfaceMuted)
                    .padding(horizontal = AgiTheme.spacing.screen, vertical = AgiTheme.spacing.sm),
            )
        }

        if (state.attachments.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AgiTheme.spacing.screen, vertical = AgiTheme.spacing.sm),
                verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.xs),
            ) {
                state.attachments.forEach { attachment ->
                    PendingAttachmentRow(
                        attachment = attachment,
                        onRemove = { onRemoveAttachment(attachment.localId) },
                    )
                }
            }
        }

        if (blocked != null) {
            Text(
                text = blocked.resolve(),
                style = AgiTheme.typography.secondary,
                color = colors.textTertiary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AgiTheme.spacing.lg),
                textAlign = TextAlign.Center,
            )
            return@Column
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = AgiTheme.spacing.sm,
                    end = AgiTheme.spacing.sm,
                    top = AgiTheme.spacing.xs,
                    bottom = AgiTheme.spacing.sm,
                ),
            verticalAlignment = Alignment.Bottom,
        ) {
            // Со скрепки три пути: снять, загрузить с телефона и взять то, что уже лежит на
            // сервере. Третий не стоит ни байта трафика — у такого файла идентификатор уже есть.
            var attachMenu by remember { mutableStateOf(false) }
            Box {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clickable { attachMenu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AttachFile,
                        contentDescription = stringResource(R.string.cd_attach_file),
                        tint = colors.textSecondary,
                    )
                }
                DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                    // Снимать может быть нечем — тогда пункта нет вовсе, а не «нажми и узнай».
                    onTakePhoto?.let { take ->
                        AttachAction(R.string.chat_attach_photo) { attachMenu = false; take() }
                    }
                    AttachAction(R.string.chat_attach_file) { attachMenu = false; onAttachFile() }
                    AttachAction(R.string.chat_attach_stored) { attachMenu = false; onPickStored() }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .background(colors.surfaceMuted, AgiTheme.shapes.control)
                    .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.md),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.input.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_input_hint),
                        style = AgiTheme.typography.body,
                        color = colors.textTertiary,
                    )
                }
                BasicTextField(
                    value = state.input,
                    onValueChange = onInputChange,
                    textStyle = AgiTheme.typography.body.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 6,
                )
            }

            Spacer(Modifier.width(AgiTheme.spacing.xs))

            // Кнопка «стоп» соседствует с отправкой, а не заменяет её: поле ввода не блокируется,
            // пока агент отвечает, и отправить второе сообщение можно прямо сейчас.
            if (state.isRunning) {
                CircleAction(
                    background = colors.surfaceMuted,
                    onClick = onStop,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Stop,
                        contentDescription = stringResource(R.string.cd_stop),
                        tint = colors.textPrimary,
                    )
                }
                Spacer(Modifier.width(AgiTheme.spacing.xs))
            }

            CircleAction(
                background = if (state.canSend) colors.action else colors.surfaceMuted,
                enabled = state.canSend,
                onClick = onSend,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = stringResource(R.string.cd_send),
                    tint = if (state.canSend) colors.onAction else colors.textTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun AttachAction(textRes: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text = stringResource(textRes), style = AgiTheme.typography.body) },
        onClick = onClick,
    )
}

@Composable
private fun CircleAction(
    background: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .background(background, AgiTheme.shapes.pill)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = { content() },
    )
}

@Composable
private fun PendingAttachmentRow(attachment: PendingAttachment, onRemove: () -> Unit) {
    val colors = AgiTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceMuted, AgiTheme.shapes.control)
            .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                // У файла с сервера имени может не быть вовсе — ни у фото из мессенджера, ни у
                // картинки, которую нарисовал агент.
                text = attachment.name.ifBlank { stringResource(R.string.chat_attachment_generic) },
                style = AgiTheme.typography.secondary,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val status = when {
                attachment.error != null -> attachment.error.resolve()
                attachment.uploading -> stringResource(R.string.chat_attachment_uploading)
                else -> null
            }
            if (status != null) {
                Text(
                    text = status,
                    style = AgiTheme.typography.caption,
                    color = if (attachment.error != null) colors.danger else colors.textTertiary,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.cd_remove),
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ChatSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AgiTheme.spacing.screen),
        verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.md),
    ) {
        repeat(5) { index ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (index % 2 == 0) Arrangement.Start else Arrangement.End,
            ) {
                Skeleton(
                    modifier = Modifier.width(if (index % 2 == 0) 220.dp else 160.dp),
                    height = 44.dp,
                    shape = AgiTheme.shapes.bubble,
                )
            }
        }
    }
}
