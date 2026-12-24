package ru.agimate.mobile.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import ru.agimate.mobile.core.platform.LocalExternalActions
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.ui.AgiBackHandler
import ru.agimate.mobile.core.ui.rememberViewLinkOpener
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.realtime.RealtimeStatus
import ru.agimate.mobile.core.ui.components.ErrorState
import ru.agimate.mobile.core.ui.components.HtmlPreviewOverlay
import ru.agimate.mobile.core.ui.components.ImageViewer
import ru.agimate.mobile.core.ui.components.RenameDialog
import ru.agimate.mobile.core.ui.components.ViewerImage
import ru.agimate.mobile.core.ui.locale.LocalAppLocale
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiMotion
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.ui.theme.chatCanvas
import ru.agimate.mobile.core.views.LocalViewSurfaceHidden
import ru.agimate.mobile.core.views.LocalViewSurfaceOverlayTracker
import ru.agimate.mobile.core.views.ViewHostContext
import ru.agimate.mobile.core.views.ViewSurfaceOverlayTracker
import ru.agimate.mobile.core.views.isItemFullyVisible
import ru.agimate.mobile.core.views.viewHostContext
import ru.agimate.mobile.data.agents.Starter
import ru.agimate.mobile.data.views.ToolCallDescriptor
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.WebchatRepository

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
internal data class OpenImage(val image: ViewerImage, val attachment: Attachment)
/** За сколько элементов до верха ленты просить следующую страницу. */
private const val LOAD_OLDER_THRESHOLD = 4

/**
 * Ближе этого к низу лента считается «у низа» и едет за новым содержимым. Дальше человек уже
 * читает историю, и дёргать её нельзя.
 */
private val STICK_TO_BOTTOM_SLOP = 120.dp

/**
 * Стоит ли лента у нижнего края, когда в неё пришла новая строка.
 *
 * У перевёрнутого списка низ — элемент 0, а lazy-список удерживает первую видимую строку по
 * ключу: когда перед ней вставляют одну или несколько строк (сообщение, разделитель дня, карточки
 * группы прогресса), она переезжает на индекс, равный числу вставленных строк, с тем же смещением.
 * Поэтому «у низа» — это либо index 0 в пределах допуска, либо всё ещё та же строка, что была
 * новейшей до обновления: тогда её ключ совпадает с [previousNewestKey]. У отмотанного вверх
 * человека первая видимая строка старше — его не двигаем. Проверка чистая, чтобы её можно было
 * проверить без Compose.
 */
internal fun isNearListBottom(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    firstVisibleItemKey: Any?,
    previousNewestKey: Any?,
    bottomSlopPx: Int,
): Boolean {
    if (firstVisibleItemScrollOffset !in 0..bottomSlopPx) return false
    if (firstVisibleItemIndex == 0) return true
    return previousNewestKey != null && firstVisibleItemKey == previousNewestKey
}

/** Проявление нового элемента ленты. Короче — и появление уже читается как рывок. */
private const val APPEAR_MS = AgiMotion.nav

// Модификаторов роли два (окно и шапка), поэтому имена говорящие, а не общий `modifier`.
@Suppress("ModifierParameter")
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
    /** Повторить упавшую страницу постарше — с полоски в верху ленты. */
    onRetryLoadOlder: () -> Unit,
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
    /** Закрыть HTML-предпросмотр вложения. */
    onCloseHtmlPreview: () -> Unit,
    /** Повторить загрузку HTML-предпросмотра после ошибки. */
    onRetryHtmlPreview: () -> Unit,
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
    /** Shared-bounds окна чата: при переходе из списка агентов раскрывается по высоте. */
    windowModifier: Modifier = Modifier,
    /** Shared-bounds блока «аватар + имя»: перетекает из строки агента в шапку. */
    headerAgentModifier: Modifier = Modifier,
    /** Кнопка «назад» в шапке; в широкой раскладке её прячут. */
    showBack: Boolean = true,
    /** С какой стороны выезжает панель переписок. */
    drawerSide: DrawerSide = DrawerSide.Start,
) {
    val colors = AgiTheme.colors
    val listState = rememberLazyListState()
    val capabilities = LocalPlatformCapabilities.current
    val externalActions = LocalExternalActions.current
    val htmlPreview = state.htmlPreview
    // Счётчик открытых меню экрана: пока они открыты, инлайн-канвасы CEF скрываются, иначе
    // heavyweight-поверхность нарисуется поверх меню (Compose Desktop рисует попапы на том же
    // полотне) и перехватит клики. Внешнее скрытие (HTML-предпросмотр) сохраняется.
    val overlayTracker = remember { ViewSurfaceOverlayTracker() }
    val outerSurfaceHidden = LocalViewSurfaceHidden.current

    // Группы разворачиваются в карточки: карточка — отдельный элемент перевёрнутого списка.
    // Платформа без inline-вью карточек не рисует — остаются строки прогресса, по которым
    // видно, чем занят агент.
    val rows = remember(state.items, state.inlineViews, state.agentId, capabilities.inlineViews) {
        val built = buildChatRows(state.items, state.inlineViews, state.agentId)
        if (capabilities.inlineViews) built else built.filterNot { it is ChatRow.Card }
    }
    // Полностью видимые карточки: частично ушедшую вью нельзя показывать под шапкой или
    // панелью ввода. Смещения берутся из layoutInfo — он уже учитывает contentPadding и
    // служебный элемент «печатает…».
    val cardKeys = remember(rows) {
        rows.filterIsInstance<ChatRow.Card>().mapTo(HashSet()) { it.key }
    }
    val density = LocalDensity.current
    val fullyVisibleCardKeys by remember(listState, cardKeys) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val viewportStart = layout.viewportStartOffset
            val viewportEnd = layout.viewportEndOffset
            layout.visibleItemsInfo
                .asSequence()
                .filter { it.key in cardKeys }
                .filter { isItemFullyVisible(it.offset, it.size, viewportStart, viewportEnd) }
                .mapTo(HashSet()) { it.key }
        }
    }
    // Высота вьюпорта ленты, доступная элементам: разница смещений учитывает перевёрнутый
    // список и видимую область padding, а сам padding вычитаем, чтобы карточка не упиралась в
    // края и не обрезалась шапкой/панелью. Окно/баннер меняют высоту — derivedState пересчитает
    // ограничение высоты инлайн-карточки.
    val listViewportHeightDp by remember(listState, density) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val span = layout.viewportEndOffset - layout.viewportStartOffset
            val available = span - layout.beforeContentPadding - layout.afterContentPadding
            if (available <= 0) null else with(density) { available.toDp().value.toInt() }
        }
    }
    val openLink = rememberViewLinkOpener()
    val locale = LocalAppLocale.current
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
    val bottomSlop = remember(density) { with(density) { STICK_TO_BOTTOM_SLOP.roundToPx() } }

    // Упавшая старая страница отключает автоподгрузку до ручного повтора: иначе лента у верха
    // просила бы её снова на каждое изменение ключей эффекта.
    LaunchedEffect(nearOldest, itemCount, state.olderError) {
        if (nearOldest && state.olderError == null) onLoadOlder()
    }
    LaunchedEffect(atBottom, itemCount) {
        if (atBottom) onReachedBottom()
    }

    // Своё отправленное сообщение, свежий ответ, растущее поле ввода, вложения и inline-карточки
    // меняют низ ленты. Едем за ними, только если человек стоял у низа: тому, кто ушёл читать
    // историю вверх, дёргать ленту нельзя.
    //
    // У перевёрнутого списка низ — элемент 0, а `firstVisibleItemScrollOffset` говорит, на сколько
    // он отъехал от края. Пустой экран и начало нового чата не листаем: у них нет низа, за которым
    // надо держаться, и открываться они должны сверху.
    //
    // `requestScrollToItem`, а не `animateScrollToItem`: обычный запрос анимации видит старую
    // раскладку до перемерки и для уже видимого элемента 0 не сдвигает ничего, а measure тут же
    // удерживает прежнюю первую строку по ключу и оставляет новую за краем. Request сбрасывает
    // ключ удержания и гарантированно ставит новую строку на index 0 на следующей перемерке.
    val newestKey = rows.firstOrNull()?.key
    // Ключ новейшей строки до этого обновления: по нему узнаём удержание, когда вставка строк
    // произвольной длины сдвигает первую видимую вглубь списка.
    var lastNewestKey by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(
        newestKey,
        state.isRunning,
        state.input.length,
        state.attachments.size,
        state.inlineViews,
    ) {
        val previousNewestKey = lastNewestKey
        lastNewestKey = newestKey
        if (state.items.isEmpty() || state.loading) return@LaunchedEffect
        // Ключ берём из раскладки, а не из rows по индексу: при `isRunning` перед строками стоит
        // служебный элемент «печатает…», и индексы LazyColumn сдвинуты относительно rows.
        val firstVisibleKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key
        val nearBottom = isNearListBottom(
            firstVisibleItemIndex = listState.firstVisibleItemIndex,
            firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
            firstVisibleItemKey = firstVisibleKey,
            previousNewestKey = previousNewestKey,
            bottomSlopPx = bottomSlop,
        )
        if (nearBottom) listState.requestScrollToItem(0)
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
    // не экран, а сам ящик. Один обработчик на весь экран: пока идёт отправка, уход уничтожил бы
    // `viewModelScope` вместе с отменой запроса и снимком черновика. Открытый ящик важнее.
    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    AgiBackHandler(enabled = drawerOpen || state.sending) { if (drawerOpen) drawerOpen = false }

    // Любой внутриоконный Compose-оверлей поверх чата: ящик, просмотрщик, диалог, меню и
    // HTML-предпросмотр. Пока он открыт, инлайн-канвасы CEF под ним скрываются.
    val overlayActive = drawerOpen || viewer != null || state.renaming != null ||
        htmlPreview != null || overlayTracker.anyOpen
    val visibleCards = fullyVisibleCardKeys

    CompositionLocalProvider(LocalViewSurfaceOverlayTracker provides overlayTracker) {
        Box(
            modifier = Modifier
                // sharedBounds снаружи fillMaxSize: при переходе из списка он перемеряет окно под
                // анимируемую высоту, а fillMaxSize заполняет уже её. Наоборот — размер был бы
                // жёстко полным экраном и высота не анимировалась бы.
                .then(windowModifier)
                .fillMaxSize()
                .clipToBounds()
                .background(colors.surface),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // Чат занимает весь экран; снизу отступают только клавиатура и навигационная
                    // панель, а статус-бар учитывается внутри шапки. Объединение вставок, а не
                    // imePadding с navigationBarsPadding под ним: клавиатура рисуется поверх
                    // навигационной панели, и два отступа подряд дали бы лишнюю полосу фона.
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
                    agentModifier = headerAgentModifier,
                    showBack = showBack,
                )

                // Полоска забирает высоту у ленты, и появлением встык она сдвигает всё содержимое
                // рывком. Раскрытие показывает, что подвинулось и почему.
                AnimatedVisibility(
                    visible = state.realtime == RealtimeStatus.Disconnected,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Text(
                        text = stringResource(Res.string.chat_realtime_lost),
                        style = AgiTheme.typography.caption,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceMuted)
                            .padding(horizontal = AgiTheme.spacing.screen, vertical = AgiTheme.spacing.sm),
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .chatCanvas(),
                    contentAlignment = Alignment.TopCenter,
                ) {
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

                        state.items.isEmpty() -> {
                            val starters = state.visibleStarters
                            val hasGreeting = starters?.greeting?.isNotBlank() == true
                            val hasStarters = starters?.items?.isNotEmpty() == true
                            val hasRecents = state.sessions.sessions.isNotEmpty()
                            val sessionsLoading =
                                state.sessions.loading && state.sessions.sessions.isEmpty()
                            val sessionsError = state.sessions.error != null
                            val isEmpty = !state.loading && state.items.isEmpty() &&
                                !state.isRunning && state.error == null
                            val mode = emptyChatMode(
                                isEmpty = isEmpty,
                                isDraft = state.isDraft,
                                closed = state.closed,
                                hasGreeting = hasGreeting,
                                hasStarters = hasStarters,
                                startersPending = state.startersPending,
                                sessionsLoading = sessionsLoading,
                                sessionsError = sessionsError,
                                hasRecents = hasRecents,
                            )
                            val greeting = starters?.greeting?.takeIf { it.isNotBlank() }
                            val startersList = starters?.items.orEmpty()
                            val moreLabel: @Composable (Int) -> String = { count ->
                                pluralStringResource(Res.plurals.chat_more_starters, count, count)
                            }
                            when (mode) {
                                // Подсказки ещё в пути: пустой экран ждёт, чтобы плейсхолдер не
                                // мелькнул перед приветствием.
                                null -> Unit

                                EmptyChatMode.Placeholder -> EmptyChatPlaceholder()

                                EmptyChatMode.StartersOnly -> EmptyChatColumn {
                                    ChatIntro(agentName = state.agentName, greeting = greeting)
                                    if (startersList.isNotEmpty()) {
                                        Spacer(Modifier.height(AgiTheme.spacing.lg))
                                        StarterList(
                                            starters = startersList,
                                            enabled = state.canSendStarter,
                                            onStarter = onStarter,
                                            onHideStarter = onHideStarter,
                                            showMoreLabel = moreLabel,
                                        )
                                    }
                                }

                                EmptyChatMode.Sections -> EmptyChatColumn {
                                    ChatIntro(agentName = state.agentName, greeting = greeting)
                                    Spacer(Modifier.height(AgiTheme.spacing.lg))
                                    ChatSections(
                                        recentSessions = state.sessions.sessions,
                                        hasMoreSessions = !state.sessions.endReached,
                                        sessionsLoading = sessionsLoading,
                                        sessionsError = state.sessions.error,
                                        activeSessionId = state.activeSessionId,
                                        drafts = state.drafts,
                                        starters = startersList,
                                        startersEnabled = state.canSendStarter,
                                        canNavigate = state.canNavigateAway,
                                        onSelectSession = { id ->
                                            if (state.canNavigateAway) {
                                                state.sessions.sessions
                                                    .firstOrNull { it.sessionId == id }
                                                    ?.let(onSelectSession)
                                            }
                                        },
                                        onShowSessions = { drawerOpen = true },
                                        onStarter = onStarter,
                                        onHideStarter = onHideStarter,
                                        onRetrySessions = onRetrySessions,
                                    )
                                }
                            }
                        }

                        else -> LazyColumn(
                            state = listState,
                            reverseLayout = true,
                            modifier = Modifier
                                .widthIn(max = READABLE_COLUMN_MAX)
                                .fillMaxSize(),
                            contentPadding = PaddingValues(
                                horizontal = AgiTheme.spacing.screen,
                                vertical = AgiTheme.spacing.md,
                            ),
                            // Выравнивание к низу, а не просто отступ между элементами.
                            // reverseLayout переворачивает порядок, но не аррангемент: короткая
                            // переписка висела бы под шапкой, оторванная от поля ввода. Зазоры
                            // между строками теперь считает каждая строка (`rowTopGapDp`): между
                            // progress-строками без карточек он 2 dp, и общий spacedBy его не дал бы.
                            verticalArrangement = Arrangement.Bottom,
                        ) {
                            // Заготовка объявлена первой: список перевёрнут, и первый элемент — самый низ.
                            //
                            // Уходит без затухания: место она освобождает ровно под пузырь ответа, и
                            // гаснущая копия оставалась бы поверх него — вместо замены вышло бы мигание.
                            if (state.isRunning) {
                                item(key = "typing") {
                                    TypingBubble(
                                        modifier = Modifier
                                            .animateItem(
                                                fadeInSpec = tween(APPEAR_MS, easing = AgiMotion.arriveEasing),
                                                fadeOutSpec = null,
                                            )
                                            .padding(top = CHAT_GAP_DP.dp),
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
                                overlayActive = overlayActive,
                                visibleCards = visibleCards,
                                outerSurfaceHidden = outerSurfaceHidden,
                                viewportHeightDp = listViewportHeightDp,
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
                                        onRetry = onRetryLoadOlder,
                                    )
                                }
                            }
                        }
                    }

                }

                // Пока вход не разрешён, писать некуда: черновик и переписка ещё не выбраны.
                if (!state.resolvingSessions && state.entryError == null) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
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
                side = drawerSide,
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

            // HTML-предпросмотр — последний слой поверх чата; лента остаётся смонтированной под
            // ним, а в широкой раскладке оверлей живёт в области переписки и не закрывает контакты.
            htmlPreview?.let { preview ->
                HtmlPreviewOverlay(
                    state = preview,
                    onBack = onCloseHtmlPreview,
                    onRetry = onRetryHtmlPreview,
                    onOpenInBrowser = externalActions::openHtmlInBrowser,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    state.renaming?.let { target ->
        RenameDialog(
            key = target.name,
            title = stringResource(
                when (target) {
                    RenameTarget.AGENT -> Res.string.chat_rename_agent_title
                    RenameTarget.SESSION -> Res.string.sessions_rename_title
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
    openLink: suspend (String) -> String?,
    onExpandView: (ToolCallDescriptor) -> Unit,
    onCollapseView: (String) -> Unit,
    onRetryView: (ToolCallDescriptor) -> Unit,
    onOpenFullScreenView: (String) -> Unit,
    onCallViewTool: suspend (connectionId: String, name: String, arguments: JsonObject) -> JsonObject,
    onViewRendererGone: (String) -> Unit,
    overlayActive: Boolean,
    visibleCards: Set<Any>,
    outerSurfaceHidden: Boolean,
    viewportHeightDp: Int?,
) {
    items(count = rows.size, key = { rows[it].key }) { index ->
        val row = rows[index]
        // Соседи уезжают на новые места пружиной, а не телепортом. Проявление — только самому
        // нижнему элементу: это и есть только что пришедшее сообщение. Подгруженная страница
        // истории для списка такая же вставка, и с проявлением у всех лента мигала бы на каждом
        // листании вверх. Появление отдано tween'у: пружина на коротком пути выглядит вялой.
        //
        // Зазор — верхний отступ самой строки: список перевёрнут, и сосед сверху — следующий
        // элемент списка. Карточки и их строка прогресса glued на 2 dp, обычный блок — 12 dp.
        val topGapDp = rowTopGapDp(row, isOldest = index == rows.lastIndex)
        val appear = Modifier
            .animateItem(
                fadeInSpec = if (index == 0) tween(APPEAR_MS, easing = AgiMotion.arriveEasing) else null,
            )
            .padding(top = topGapDp.dp)

        when (row) {
            is ChatRow.Message -> when (val item = row.item) {
                is ChatItem.Bubble -> MessageBubble(
                    message = item.message,
                    fileUrl = fileUrl,
                    actions = actions,
                    onOpenPlans = onOpenPlans,
                    onOpenImage = onOpenImage,
                    modifier = appear,
                )

                is ChatItem.Progress -> ProgressRow(item, modifier = appear)

                is ChatItem.DaySeparator -> DaySeparatorRow(item.label, modifier = appear)
            }

            is ChatRow.Card -> {
                val agentId = state.agentId ?: return@items
                val card = state.inlineViews.cards[row.ref.toolCallId]
                val phase = card?.phase ?: InlineViewPhase.Collapsed
                // Канвас CEF — heavyweight: он рисуется поверх Compose и ловит клики. Поэтому он
                // скрывается, если карточка видна не целиком, если поверх открыт любой оверлей
                // (ящик, просмотрщик, диалог, меню) или внешний слой уже попросил скрытия.
                val surfaceHidden = outerSurfaceHidden || overlayActive || row.key !in visibleCards
                CompositionLocalProvider(LocalViewSurfaceHidden provides surfaceHidden) {
                    InlineViewCard(
                        ref = row.ref,
                        state = card,
                        hostContext = hostContext,
                        background = AgiTheme.colors.background,
                        viewportHeightDp = viewportHeightDp,
                        itemGapDp = topGapDp,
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
}

