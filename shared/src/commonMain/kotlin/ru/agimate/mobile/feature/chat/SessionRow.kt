package ru.agimate.mobile.feature.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.ui.components.draftLine
import ru.agimate.mobile.core.ui.format.LocalTimeFormat
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.data.drafts.Draft
import ru.agimate.mobile.data.webchat.ChatSession

/**
 * Строка переписки — общая для ящика чата и «Недавних» на экране нового чата.
 *
 * Долгого нажатия здесь нет: переименование живёт в меню шапки, и жест, который в одном месте
 * открывает меню, а в другом — сразу диалог, был бы двумя разными правилами об одном.
 */
@Composable
fun SessionRow(
    session: ChatSession,
    draft: Draft?,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Вторая строка с последним сообщением; на экране нового чата строка живёт без неё. */
    showPreview: Boolean = true,
) {
    val colors = AgiTheme.colors
    val timeFormat = LocalTimeFormat.current
    val shape = AgiTheme.shapes.control
    val unreadVisible = session.unreadCount > 0 && !isActive
    val dimming = (if (session.isClosed) 0.55f else 1f) * (if (enabled) 1f else 0.45f)
    val background = if (isActive) colors.accent.copy(alpha = 0.10f) else Color.Transparent
    val border = if (isActive) colors.accent.copy(alpha = 0.40f) else Color.Transparent
    val title = session.title?.takeIf { it.isNotBlank() }
        ?: stringResource(Res.string.sessions_untitled)
    val previewColor = if (unreadVisible) colors.textPrimary else colors.textSecondary

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(dimming)
            .clip(shape)
            .background(background, shape)
            .border(1.dp, border, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = if (unreadVisible) {
                    AgiTheme.typography.subtitle.copy(fontWeight = FontWeight.SemiBold)
                } else {
                    AgiTheme.typography.subtitle
                },
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!showPreview) {
                if (session.isClosed) {
                    Spacer(Modifier.width(AgiTheme.spacing.sm))
                    ClosedBadge()
                }
                if (unreadVisible) {
                    Spacer(Modifier.width(AgiTheme.spacing.sm))
                    UnreadBadge(count = session.unreadCount)
                }
            }
            Spacer(Modifier.width(AgiTheme.spacing.sm))
            Text(
                text = timeFormat.shortDateTime(session.lastActivityAt ?: session.createdAt),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
            )
        }

        if (!showPreview) return@Column

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (session.isRunning) {
                // Работающий агент важнее черновика: это происходит прямо сейчас, а черновик ждёт.
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RunningDots()
                    Spacer(Modifier.width(AgiTheme.spacing.xs))
                    Text(
                        text = stringResource(Res.string.sessions_working),
                        style = AgiTheme.typography.secondary,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = previewLine(session, draft),
                    style = AgiTheme.typography.secondary,
                    color = previewColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (session.isClosed) {
                Spacer(Modifier.width(AgiTheme.spacing.sm))
                ClosedBadge()
            }
            if (unreadVisible) {
                Spacer(Modifier.width(AgiTheme.spacing.sm))
                UnreadBadge(count = session.unreadCount)
            }
        }
    }
}

/**
 * Вторая строка, когда агент не работает: черновик важнее последнего сообщения — человек начал
 * писать и не дописал, и молчать об этом строка не должна.
 */
@Composable
private fun previewLine(session: ChatSession, draft: Draft?): AnnotatedString {
    if (draft != null) return draftLine(draft.preview.resolve())
    return when (val preview = sessionRowPreview(session)) {
        is SessionRowPreview.Message -> AnnotatedString(
            if (preview.fromAgent) {
                preview.text
            } else {
                stringResource(Res.string.contacts_preview_own, preview.text)
            }
        )
        SessionRowPreview.Attached -> AnnotatedString(stringResource(Res.string.chat_attachment_generic))
        SessionRowPreview.Empty -> AnnotatedString(stringResource(Res.string.sessions_empty_preview))
    }
}

@Composable
private fun RunningDots() {
    val accent = AgiTheme.colors.accent
    val transition = rememberInfiniteTransition(label = "session-running")
    Row(verticalAlignment = Alignment.CenterVertically) {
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
                label = "session-running-dot-$index",
            )
            val opacity = if (AgiTheme.reducedMotion) 0.6f else alpha
            if (index > 0) Spacer(Modifier.width(3.dp))
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(accent.copy(alpha = opacity), AgiTheme.shapes.pill)
            )
        }
    }
}

@Composable
private fun ClosedBadge() {
    val colors = AgiTheme.colors
    Box(
        modifier = Modifier
            .background(colors.surfaceMuted, AgiTheme.shapes.pill)
            .padding(horizontal = 7.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(Res.string.sessions_closed),
            style = AgiTheme.typography.caption,
            color = colors.textTertiary,
        )
    }
}

@Composable
private fun UnreadBadge(count: Long) {
    val colors = AgiTheme.colors
    Box(
        modifier = Modifier
            .background(colors.accent, AgiTheme.shapes.pill)
            .padding(horizontal = 7.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = AgiTheme.typography.caption,
            color = if (colors.isDark) colors.onAction else colors.surface,
        )
    }
}
