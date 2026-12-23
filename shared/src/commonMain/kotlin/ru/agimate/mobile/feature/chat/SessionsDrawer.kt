package ru.agimate.mobile.feature.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.ui.components.ErrorState
import ru.agimate.mobile.core.ui.components.SecondaryButton
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.data.drafts.Draft

private val DRAWER_WIDTH = 288.dp
private const val DRAWER_ANIM_MS = 200

/**
 * С какой стороны выезжает панель переписок: слева на узком экране, справа в широкой раскладке.
 *
 * Сторона физическая — лево/право как в LTR, а не логические start/end: приложение только LTR,
 * поэтому `LocalLayoutDirection` здесь не учитывается.
 */
enum class DrawerSide { Start, End }

/**
 * Ящик переписок агента: выезжает с указанной стороны [side] поверх чата и закрывается
 * затемнением, крестиком или системным «назад».
 *
 * `AgiBackHandler` живёт в [ChatScreen] — один на экран: ящик и отмена отправки не должны спорить за
 * одну кнопку. Закрытый ящик не рисуется вовсе, чтобы невидимая панель не забирала нажатия.
 */
@Composable
fun SessionsDrawer(
    open: Boolean,
    sessionsState: ChatSessionsState,
    agentKnown: Boolean,
    sessionLoadError: UiText?,
    activeSessionId: String?,
    drafts: Map<String, Draft>,
    canNavigate: Boolean,
    onClose: () -> Unit,
    onSelect: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetrySessions: () -> Unit,
    onRetrySessionLoad: () -> Unit,
    side: DrawerSide = DrawerSide.Start,
) {
    if (!open) return
    val colors = AgiTheme.colors
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(DRAWER_ANIM_MS),
        label = "sessions-drawer",
    )

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = if (side == DrawerSide.End) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress }
                .background(Color.Black.copy(alpha = 0.3f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose,
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .width(DRAWER_WIDTH)
                .graphicsLayer {
                    translationX = if (side == DrawerSide.End) {
                        size.width * (1f - progress)
                    } else {
                        -size.width * (1f - progress)
                    }
                }
                .background(colors.surface)
                .statusBarsPadding()
                .navigationBarsPadding()
                // Пустое место панели не должно пропускать нажатие к затемнению под ней.
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            DrawerHeader(onClose = onClose)
            DrawerBody(
                modifier = Modifier.weight(1f),
                sessionsState = sessionsState,
                agentKnown = agentKnown,
                sessionLoadError = sessionLoadError,
                activeSessionId = activeSessionId,
                drafts = drafts,
                canNavigate = canNavigate,
                onClose = onClose,
                onSelect = onSelect,
                onLoadMore = onLoadMore,
                onRetrySessions = onRetrySessions,
                onRetrySessionLoad = onRetrySessionLoad,
            )
        }
    }
}

@Composable
private fun DrawerHeader(onClose: () -> Unit) {
    val colors = AgiTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(start = AgiTheme.spacing.md, end = AgiTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.chat_menu_sessions),
            style = AgiTheme.typography.subtitle,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AgiIcons.Close,
                contentDescription = stringResource(Res.string.action_close),
                tint = colors.textPrimary,
            )
        }
    }
}

@Composable
private fun DrawerBody(
    modifier: Modifier,
    sessionsState: ChatSessionsState,
    agentKnown: Boolean,
    sessionLoadError: UiText?,
    activeSessionId: String?,
    drafts: Map<String, Draft>,
    canNavigate: Boolean,
    onClose: () -> Unit,
    onSelect: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetrySessions: () -> Unit,
    onRetrySessionLoad: () -> Unit,
) {
    val error = sessionsState.error
    val sessionsEmpty = sessionsState.sessions.isEmpty()
    when {
        !agentKnown -> if (sessionLoadError != null) {
            DrawerError(
                message = sessionLoadError.resolve(),
                onRetry = onRetrySessionLoad,
                modifier = modifier,
            )
        } else {
            DrawerLoading(modifier)
        }

        sessionsEmpty && sessionsState.loading -> DrawerLoading(modifier)

        error != null && sessionsEmpty -> DrawerError(
            message = error.resolve(),
            onRetry = onRetrySessions,
            modifier = modifier,
        )

        sessionsState.loaded && sessionsEmpty -> DrawerNote(
            text = stringResource(Res.string.sessions_empty),
            modifier = modifier,
        )

        else -> DrawerList(
            modifier = modifier,
            sessionsState = sessionsState,
            activeSessionId = activeSessionId,
            drafts = drafts,
            canNavigate = canNavigate,
            onClose = onClose,
            onSelect = onSelect,
            onLoadMore = onLoadMore,
            onRetrySessions = onRetrySessions,
        )
    }
}

@Composable
private fun DrawerLoading(modifier: Modifier) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(Res.string.sessions_loading),
            style = AgiTheme.typography.secondary,
            color = AgiTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DrawerError(message: String, onRetry: () -> Unit, modifier: Modifier) {
    Box(modifier = modifier.fillMaxWidth()) {
        ErrorState(message = message, onRetry = onRetry)
    }
}

@Composable
private fun DrawerListError(message: String, onRetry: () -> Unit) {
    val colors = AgiTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.xs),
    ) {
        Text(
            text = message,
            style = AgiTheme.typography.secondary,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(Res.string.action_retry),
            style = AgiTheme.typography.secondary.copy(fontWeight = FontWeight.Medium),
            color = colors.accentText,
            modifier = Modifier
                .clip(AgiTheme.shapes.control)
                .clickable(onClick = onRetry)
                .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.xs),
        )
    }
}

@Composable
private fun DrawerNote(text: String, modifier: Modifier) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = AgiTheme.typography.secondary,
            color = AgiTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DrawerList(
    modifier: Modifier,
    sessionsState: ChatSessionsState,
    activeSessionId: String?,
    drafts: Map<String, Draft>,
    canNavigate: Boolean,
    onClose: () -> Unit,
    onSelect: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetrySessions: () -> Unit,
) {
    val colors = AgiTheme.colors
    val error = sessionsState.error
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        items(sessionsState.sessions, key = { it.sessionId }) { session ->
            val active = session.sessionId == activeSessionId
            SessionRow(
                session = session,
                draft = drafts[session.sessionId],
                isActive = active,
                enabled = canNavigate || active,
                onClick = {
                    // Активная переписка уже открыта: тап лишь убирает ящик, даже пока идёт
                    // отправка, — экран при этом остаётся на месте.
                    if (active) {
                        onClose()
                    } else if (canNavigate) {
                        onSelect(session.sessionId)
                    }
                },
                modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm, vertical = 2.dp),
            )
        }
        // На непустом списке экран ошибки не рисуется, а неудачная догрузка или обновление
        // не должны оставаться без обратной связи.
        if (error != null && sessionsState.sessions.isNotEmpty()) {
            item(key = "sessions-error") {
                DrawerListError(
                    message = error.resolve(),
                    onRetry = if (sessionsState.loadMoreFailed) onLoadMore else onRetrySessions,
                )
            }
        }
        if (!sessionsState.endReached && !sessionsState.loadingMore) {
            item(key = "load-more") {
                SecondaryButton(
                    text = stringResource(Res.string.sessions_load_more),
                    onClick = onLoadMore,
                    modifier = Modifier.padding(
                        horizontal = AgiTheme.spacing.md,
                        vertical = AgiTheme.spacing.md,
                    ),
                )
            }
        } else if (sessionsState.loadingMore) {
            item(key = "loading-more") {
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
        }
    }
}
