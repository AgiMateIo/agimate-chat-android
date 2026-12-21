package ru.agimate.mobile.feature.chat

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.ui.AgiBackHandler
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.core.ui.windowSizeDp
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.realtime.RealtimeStatus
import ru.agimate.mobile.core.ui.components.AgentAvatar
import ru.agimate.mobile.core.ui.components.ErrorState
import ru.agimate.mobile.core.ui.components.ImageViewer
import ru.agimate.mobile.core.ui.components.MarkdownText
import ru.agimate.mobile.core.ui.components.RenameDialog
import ru.agimate.mobile.core.ui.components.SecondaryButton
import ru.agimate.mobile.core.ui.components.Skeleton
import ru.agimate.mobile.core.ui.components.ViewerImage
import ru.agimate.mobile.core.ui.format.LocalTimeFormat
import ru.agimate.mobile.core.ui.locale.LocalAppLocale
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.share.FileNotice
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiMotion
import ru.agimate.mobile.core.ui.theme.AgiShapes
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.ui.theme.chatCanvas
import ru.agimate.mobile.core.views.PlatformViewHost
import ru.agimate.mobile.core.views.ViewCallData
import ru.agimate.mobile.core.views.ViewCsp
import ru.agimate.mobile.core.views.ViewHostContext
import ru.agimate.mobile.core.views.viewHostContext
import ru.agimate.mobile.data.agents.Starter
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

/**
 * Ближе этого к низу лента считается «у низа» и едет за новым содержимым. Дальше человек уже
 * читает историю, и дёргать её нельзя.
 */
private val STICK_TO_BOTTOM_SLOP = 120.dp

/** Сколько строк растёт поле ввода; дальше оно скроллится само. */
private const val MAX_COMPOSER_ROWS = 5

/** Радиус стеклянной карточки композера. */
private val COMPOSER_RADIUS = 16.dp

/** Размер текста поля ввода: на телефоне 16 sp. */
private val COMPOSER_TEXT_SIZE = 16.sp

/** Читаемая колонка ленты, нового чата и композера: 48 rem. */
private val READABLE_COLUMN_MAX = 768.dp

/** С этой ширины экрана пузыри уже, чтобы строка не растягивалась на планшете. */
private const val WIDE_LAYOUT_DP = 600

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
) {
    val colors = AgiTheme.colors
    val listState = rememberLazyListState()
    val capabilities = LocalPlatformCapabilities.current

    // Группы разворачиваются в карточки: карточка — отдельный элемент перевёрнутого списка.
    // Платформа без inline-вью карточек не рисует — остаются строки прогресса, по которым
    // видно, чем занят агент.
    val rows = remember(state.items, state.inlineViews, state.agentId, capabilities.inlineViews) {
        val built = buildChatRows(state.items, state.inlineViews, state.agentId)
        if (capabilities.inlineViews) built else built.filterNot { it is ChatRow.Card }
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
    val density = LocalDensity.current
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
        val appear = Modifier
            .animateItem(
                fadeInSpec = if (index == 0) tween(APPEAR_MS, easing = AgiMotion.arriveEasing) else null,
            )
            .padding(top = rowTopGapDp(row, isOldest = index == rows.lastIndex).dp)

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
    onOpenLink: suspend (String) -> String?,
    onRendererGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val phase = state?.phase ?: InlineViewPhase.Collapsed
    val expanded = phase != InlineViewPhase.Collapsed
    val screenHeight = windowSizeDp().height.value.roundToInt()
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
                imageVector = AgiIcons.Window,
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
                    if (expanded) Res.string.chat_view_hide else Res.string.chat_view_show,
                ),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
            )
            Icon(
                imageVector = if (expanded) AgiIcons.ExpandLess else AgiIcons.ExpandMore,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
            // Полный экран доступен и из свёрнутой карточки: он сам загружает вызов и страницу,
            // а карточка под ним остаётся свёрнутой.
            IconButton(onClick = onFullScreen) {
                Icon(
                    imageVector = AgiIcons.OpenInNew,
                    contentDescription = stringResource(Res.string.chat_view_full_screen),
                    tint = colors.textTertiary,
                )
            }
        }

        if (expanded) {
            when (phase) {
                InlineViewPhase.Loading -> ViewCardPlaceholder(stringResource(Res.string.views_loading))
                is InlineViewPhase.AwaitingResult ->
                    ViewCardPlaceholder(stringResource(Res.string.chat_view_waiting))
                is InlineViewPhase.Ready -> key(state?.revision ?: 0) {
                    PlatformViewHost(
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
                    retry = stringResource(Res.string.action_retry),
                    onRetry = onRetry,
                )
                InlineViewPhase.Unavailable -> ViewCardMessage(
                    message = stringResource(Res.string.chat_view_unavailable),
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
            text = stringResource(Res.string.sessions_loading),
            style = AgiTheme.typography.secondary,
            color = AgiTheme.colors.textSecondary,
        )
    }
}

// Модификатор относится только к блоку «аватар + имя», а не ко всей шапке.
@Suppress("ModifierParameter")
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
    agentModifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val timeFormat = LocalTimeFormat.current
    val capabilities = LocalPlatformCapabilities.current
    var menuOpen by remember { mutableStateOf(false) }

    val closedAt = state.closedAt
    val baseTitle = state.sessionTitle ?: stringResource(Res.string.sessions_untitled)
    val closedSuffix = if (state.closed && closedAt != null) {
        " · " + stringResource(Res.string.chat_header_closed, timeFormat.shortDateTime(closedAt))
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
                imageVector = AgiIcons.ArrowBack,
                contentDescription = stringResource(Res.string.action_back),
                tint = if (state.sending) colors.textTertiary else colors.textPrimary,
            )
        }

        Row(
            modifier = Modifier.weight(1f).then(agentModifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                    onClickLabel = stringResource(Res.string.chat_rename_session_action),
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
        }

        Box {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clickable { menuOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AgiIcons.Menu,
                    contentDescription = stringResource(Res.string.chat_menu),
                    tint = colors.textPrimary,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(Res.string.chat_menu_new_session),
                            style = AgiTheme.typography.body,
                        )
                    },
                    // Без агента черновик нечем адресовать; пока вход не разрешён или упал,
                    // экран занят заглушкой/ошибкой и пункт не должен обещать переход. На
                    // открытом черновике он остаётся видимым, но ничего не делает.
                    enabled = !state.sending && state.agentKnown &&
                        !state.resolvingSessions && state.entryError == null,
                    onClick = {
                        menuOpen = false
                        if (!state.isDraft) onNewChat()
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(Res.string.chat_menu_sessions),
                            style = AgiTheme.typography.body,
                        )
                    },
                    trailingIcon = if (drawerOpen) {
                        {
                            Icon(
                                imageVector = AgiIcons.Check,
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
                                text = stringResource(Res.string.sessions_rename),
                                style = AgiTheme.typography.body,
                            )
                        },
                        enabled = !state.sending && !state.closing,
                        onClick = { menuOpen = false; onRename(RenameTarget.SESSION) },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(Res.string.chat_menu_files),
                                style = AgiTheme.typography.body,
                            )
                        },
                        onClick = { menuOpen = false; onOpenFiles() },
                    )
                    // Только у известного агента: у переписки, открытой по пушу без id, вью
                    // спросить не у кого. Платформа без вью-пространства пункт не показывает.
                    val agentId = state.agentId
                    if (agentId != null && capabilities.agentViews) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(Res.string.chat_menu_views),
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
                                    text = stringResource(Res.string.chat_menu_rename_agent),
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
                                    text = stringResource(Res.string.chat_menu_close_session),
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
    val timeFormat = LocalTimeFormat.current
    val own = message.isOwn
    val isError = message.stream == MessageStream.ERROR
    val text = message.text
    val hasText = !text.isNullOrBlank()
    // Известную ошибку показываем сами; неизвестный код или старый бэкенд — серверным текстом.
    val errorContent = if (isError) message.error?.content() else null
    var menuOpen by remember { mutableStateOf(false) }

    val background = when {
        isError -> colors.bubbleError
        own -> colors.bubbleOwn
        else -> colors.bubbleAgent
    }
    val textColor = when {
        isError -> colors.bubbleErrorText
        own -> colors.bubbleOwnText
        else -> colors.bubbleAgentText
    }
    val borderColor = when {
        isError -> colors.bubbleErrorBorder
        own -> colors.bubbleOwnBorder
        else -> null
    }
    val shape = bubbleShape(own && !isError)
    val bubbleStyle = bubbleTextStyle()
    val wide = windowSizeDp().width >= WIDE_LAYOUT_DP.dp

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // Пузырь занимает не больше 85% строки на телефоне и 80% на широком экране: длинный
        // ответ не растягивается в полосу на всю ширину планшета.
        val maxBubbleWidth = maxWidth * if (wide) 0.80f else 0.85f
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (own && !isError) Arrangement.End else Arrangement.Start,
        ) {
            // Box — якорь меню: оно должно выйти у пузыря, а не у края экрана.
            Box {
                Column(
                    modifier = Modifier
                        .widthIn(max = maxBubbleWidth)
                        .background(background, shape)
                        .then(
                            if (borderColor != null) {
                                Modifier.border(1.dp, borderColor, shape)
                            } else {
                                Modifier
                            }
                        )
                        // Долгое нажатие — только у сообщения с текстом: пузырь из одного вложения
                        // весь и есть вложение, и меню там своё, файловое.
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
                            Text(text = text, style = bubbleStyle, color = textColor)
                        } else {
                            // Ответ агента — markdown: списки, жирный, код, ссылки, таблицы.
                            MarkdownText(
                                content = text,
                                textColor = textColor,
                                modifier = Modifier,
                                textStyle = bubbleStyle,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (message.pending) {
                                stringResource(Res.string.chat_message_sending)
                            } else {
                                timeFormat.messageStamp(message.createdAt)
                            },
                            style = AgiTheme.typography.caption.copy(fontSize = 10.sp),
                            color = if (isError) {
                                colors.danger.copy(alpha = 0.70f)
                            } else {
                                colors.textSecondary
                            },
                        )
                    }
                }

                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(Res.string.action_share),
                                style = AgiTheme.typography.body,
                            )
                        },
                        onClick = { menuOpen = false; actions.onShare(message) },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(Res.string.action_copy),
                                style = AgiTheme.typography.body,
                            )
                        },
                        onClick = { menuOpen = false; actions.onCopy(message) },
                    )
                }
            }
        }
    }
}

/** Радиус — панельная роль темы; срезанный угол показывает, с чьей стороны пузырь. */
private val bubbleRadius = AgiShapes.bubbleRadius
private val bubbleTail = 6.dp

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

    private val lock = SynchronizedObject()

    /** Порядок недавности: прочитанный или записанный ключ переезжает в конец. */
    private val ratios = LinkedHashMap<String, Float>()

    operator fun get(fileId: String?): Float? = synchronized(lock) {
        fileId?.let { key ->
            val ratio = ratios.remove(key)
            if (ratio != null) ratios[key] = ratio
            ratio
        }
    }

    operator fun set(fileId: String?, ratio: Float) {
        fileId ?: return
        synchronized(lock) {
            ratios.remove(fileId)
            ratios[fileId] = ratio
            if (ratios.size > MAX) {
                ratios.keys.firstOrNull()?.let { ratios.remove(it) }
            }
        }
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
                            imageVector = AgiIcons.BrokenImage,
                            contentDescription = stringResource(Res.string.viewer_load_failed),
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
                    imageVector = AgiIcons.AttachFile,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(AgiTheme.spacing.sm))
                Text(
                    text = attachment.name ?: stringResource(Res.string.chat_attachment_generic),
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
                            text = stringResource(Res.string.action_open),
                            style = AgiTheme.typography.body,
                        )
                    },
                    onClick = { menuOpen = false; actions.onOpenFile(attachment) },
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(Res.string.action_save),
                        style = AgiTheme.typography.body,
                    )
                },
                onClick = { menuOpen = false; actions.onSaveFile(attachment) },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(Res.string.action_share),
                        style = AgiTheme.typography.body,
                    )
                },
                onClick = { menuOpen = false; actions.onShareFile(attachment) },
            )
        }
    }
}

/**
 * Строка шага агента: компактная, слева, без раскрытия.
 *
 * Шагов бывает десяток подряд, и пузырями они превращают ленту в лог — но выбросить их нельзя:
 * человек по ним видит, чем агент занят. Поэтому строка мелкая, курсивная и не отвлекает.
 */
@Composable
private fun ProgressRow(item: ChatItem.Progress, modifier: Modifier = Modifier) {
    val colors = AgiTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = AgiIcons.Settings,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(AgiTheme.spacing.xs))
        Text(
            text = item.message.text.orEmpty(),
            style = AgiTheme.typography.caption.copy(
                fontSize = 12.sp,
                fontStyle = FontStyle.Italic,
            ),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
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
 * Заготовка ответа — плашка агента с точками и подписью, стоящая там, где вырастет сам ответ.
 *
 * Ответ приходит одним куском: сервер стримит только промежуточные шаги, а готовый текст публикует
 * целиком. Без заготовки полотно возникало бы на пустом месте; с ней приход ответа читается как
 * замена уже стоящего элемента, а не как рывок.
 */
@Composable
private fun TypingBubble(modifier: Modifier = Modifier) {
    val colors = AgiTheme.colors
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Row(
            modifier = Modifier
                .background(colors.surfaceMuted, RoundedCornerShape(8.dp))
                .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TypingDots()
            Spacer(Modifier.width(AgiTheme.spacing.sm))
            Text(
                text = stringResource(Res.string.chat_agent_working),
                style = AgiTheme.typography.caption.copy(fontSize = 12.sp),
                color = colors.textSecondary,
            )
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
            text = stringResource(Res.string.action_retry),
            onClick = onRetry,
        )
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
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val capabilities = LocalPlatformCapabilities.current
    val blocked = state.composerBlockedReason
    val cardShape = RoundedCornerShape(COMPOSER_RADIUS)

    // Пока полоска уезжает, ошибки в состоянии уже нет, и текст ей нужен последний показанный —
    // иначе схлопывание шло бы по пустой строке.
    var lastError by remember { mutableStateOf<UiText?>(null) }
    LaunchedEffect(state.sendError) {
        state.sendError?.let { lastError = it }
    }

    Column(
        modifier = modifier
            .widthIn(max = READABLE_COLUMN_MAX)
            .fillMaxWidth()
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

        if (blocked != null) {
            // Закрытая переписка и выключенный агент: вместо поля — стеклянная плашка с причиной.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.sm)
                    .shadow(6.dp, cardShape)
                    .clip(cardShape)
                    .background(colors.surface.copy(alpha = 0.75f))
                    .border(1.dp, colors.hairline, cardShape)
                    .padding(horizontal = AgiTheme.spacing.lg, vertical = AgiTheme.spacing.md),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = blocked.resolve(),
                    style = AgiTheme.typography.secondary,
                    color = colors.textTertiary,
                    textAlign = TextAlign.Center,
                )
            }
            return@Column
        }

        val focusSource = remember { MutableInteractionSource() }
        val focused by focusSource.collectIsFocusedAsState()
        // Кольцо фокуса живёт снаружи карточки и всегда занимает свои 2 dp: иначе при фокусе
        // поле прыгало бы на пару пикселей.
        val ringColor = if (focused) colors.accent.copy(alpha = 0.40f) else Color.Transparent
        val borderColor = if (focused) colors.accent.copy(alpha = 0.60f) else colors.hairline

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = AgiTheme.spacing.sm,
                    end = AgiTheme.spacing.sm,
                    top = AgiTheme.spacing.xs,
                    bottom = AgiTheme.spacing.sm,
                )
                .border(2.dp, ringColor, RoundedCornerShape(COMPOSER_RADIUS + 2.dp))
                .padding(2.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(6.dp, cardShape)
                    .clip(cardShape)
                    .background(colors.surface.copy(alpha = 0.75f))
                    .border(1.dp, borderColor, cardShape)
                    .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
            ) {
                // Поле растёт до MAX_COMPOSER_ROWS строк и дальше скроллится само.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (state.input.isEmpty()) {
                        Text(
                            text = stringResource(Res.string.chat_input_hint),
                            style = AgiTheme.typography.body.copy(fontSize = COMPOSER_TEXT_SIZE),
                            color = colors.textTertiary,
                        )
                    }
                    BasicTextField(
                        value = state.input,
                        onValueChange = onInputChange,
                        enabled = !state.sending,
                        textStyle = AgiTheme.typography.body.copy(
                            fontSize = COMPOSER_TEXT_SIZE,
                            color = colors.textPrimary,
                        ),
                        cursorBrush = SolidColor(colors.accent),
                        maxLines = MAX_COMPOSER_ROWS,
                        interactionSource = focusSource,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(AgiTheme.spacing.xs))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // У «+» три пути: снять, загрузить с телефона и взять то, что уже лежит на
                    // сервере. Третий не стоит ни байта трафика — у такого файла id уже есть.
                    var attachMenu by remember { mutableStateOf(false) }
                    Box {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .background(colors.surfaceMuted, AgiTheme.shapes.pill)
                                .clickable(enabled = !state.sending) { attachMenu = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = AgiIcons.Add,
                                contentDescription = stringResource(Res.string.cd_attach_file),
                                tint = if (state.sending) colors.textTertiary else colors.textSecondary,
                            )
                        }
                        DropdownMenu(
                            expanded = attachMenu,
                            onDismissRequest = { attachMenu = false },
                        ) {
                            // Снимать может быть нечем — тогда пункта нет вовсе, а не «нажми и узнай».
                            if (capabilities.photoCapture) {
                                onTakePhoto?.let { take ->
                                    AttachAction(
                                        textRes = Res.string.chat_attach_photo,
                                        enabled = !state.sending,
                                    ) { attachMenu = false; take() }
                                }
                            }
                            // Без системного пикера файл с устройства не выбрать; свои файлы
                            // на сервере остаются доступны через «из хранилища».
                            if (capabilities.filePicker) {
                                AttachAction(
                                    textRes = Res.string.chat_attach_file,
                                    enabled = !state.sending,
                                ) { attachMenu = false; onAttachFile() }
                            }
                            AttachAction(
                                textRes = Res.string.chat_attach_stored,
                                enabled = !state.sending,
                            ) { attachMenu = false; onPickStored() }
                        }
                    }

                    Spacer(Modifier.width(AgiTheme.spacing.xs))

                    if (state.attachments.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(AgiTheme.spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            state.attachments.forEach { attachment ->
                                key(attachment.localId) {
                                    PendingAttachmentChip(
                                        attachment = attachment,
                                        removeEnabled = !state.sending,
                                        onRemove = { onRemoveAttachment(attachment.localId) },
                                    )
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }

                    // Остановка соседствует с отправкой, а не заменяет её: поле ввода не
                    // блокируется, пока агент отвечает, и отправить второе сообщение можно сразу.
                    if (state.isRunning) {
                        Spacer(Modifier.width(AgiTheme.spacing.xs))
                        StopAction(
                            stopping = state.stopping,
                            enabled = state.canStop,
                            onClick = onStop,
                        )
                    }

                    Spacer(Modifier.width(AgiTheme.spacing.xs))

                    CircleAction(
                        background = if (state.canSend) colors.action else colors.surfaceMuted,
                        enabled = state.canSend,
                        onClick = onSend,
                    ) {
                        if (state.sending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = colors.textTertiary,
                            )
                        } else {
                            Icon(
                                imageVector = AgiIcons.Send,
                                contentDescription = stringResource(Res.string.cd_send),
                                tint = if (state.canSend) colors.onAction else colors.textTertiary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Квадратная кнопка остановки: во время подтверждения показывает подпись и не нажимается. */
@Composable
private fun StopAction(
    stopping: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = AgiTheme.colors
    val tint = if (enabled) colors.textPrimary else colors.textTertiary
    Row(
        modifier = Modifier
            .height(44.dp)
            .background(colors.surfaceMuted, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = AgiTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = AgiIcons.Stop,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(AgiTheme.spacing.xs))
        Text(
            text = stringResource(if (stopping) Res.string.chat_stopping else Res.string.cd_stop),
            style = AgiTheme.typography.secondary,
            color = tint,
        )
    }
}

@Composable
private fun AttachAction(textRes: StringResource, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        enabled = enabled,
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

/** Вложение в нижнем ряду композера: имя, состояние и крестик — всё в одну строку. */
@Composable
private fun PendingAttachmentChip(
    attachment: PendingAttachment,
    removeEnabled: Boolean,
    onRemove: () -> Unit,
) {
    val colors = AgiTheme.colors
    val status = when {
        attachment.error != null -> attachment.error.resolve()
        attachment.uploading -> stringResource(Res.string.chat_attachment_uploading)
        else -> null
    }
    Row(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .background(colors.surfaceMuted, AgiTheme.shapes.control)
            .padding(start = AgiTheme.spacing.sm, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.widthIn(max = 180.dp)) {
            Text(
                // У файла с сервера имени может не быть вовсе — ни у фото из мессенджера, ни у
                // картинки, которую нарисовал агент.
                text = attachment.name.ifBlank { stringResource(Res.string.chat_attachment_generic) },
                style = AgiTheme.typography.secondary,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (status != null) {
                Text(
                    text = status,
                    style = AgiTheme.typography.caption,
                    color = if (attachment.error != null) colors.danger else colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clickable(enabled = removeEnabled, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AgiIcons.Close,
                contentDescription = stringResource(Res.string.cd_remove),
                tint = if (removeEnabled) colors.textSecondary else colors.textTertiary,
                modifier = Modifier.size(16.dp),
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
