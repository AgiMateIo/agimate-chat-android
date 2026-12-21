package ru.agimate.mobile.feature.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ru.agimate.mobile.shared.R
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiMotion
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.data.agents.Starter
import ru.agimate.mobile.data.drafts.Draft
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.feature.sessions.SessionRow

/** Сколько последних переписок показывается на экране нового чата. */
internal const val RECENT_SESSIONS = 4

private const val SECTIONS_SLIDE_MS = 220
private val SECTIONS_PANEL_RADIUS = 16.dp
private val SECTIONS_TAB_RADIUS = 10.dp
private val SECTIONS_TAB_HEIGHT = 36.dp
private const val SECTIONS_GLASS_ALPHA = 0.8f

private enum class SectionsTab { Recents, Starters }

/**
 * Разделы черновика: недавние переписки и, если у агента есть подсказки, вкладка «С чего начать».
 *
 * По умолчанию открыты недавние. Переключение — слайд 220 ms; пока панели едут, они не принимают
 * нажатия, чтобы тап не попал в уезжающую вкладку. При включённом reduced motion переключение
 * мгновенное, уходящая панель не рисуется вовсе.
 */
@Composable
fun ChatSections(
    recentSessions: List<ChatSession>,
    hasMoreSessions: Boolean,
    sessionsLoading: Boolean,
    sessionsError: UiText?,
    activeSessionId: String?,
    drafts: Map<String, Draft>,
    starters: List<Starter>,
    startersEnabled: Boolean,
    canNavigate: Boolean = true,
    onSelectSession: (String) -> Unit,
    onShowSessions: () -> Unit,
    onStarter: (Starter) -> Unit,
    onHideStarter: (Starter) -> Unit,
    onRetrySessions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val hasStarters = starters.isNotEmpty()
    var tab by rememberSaveable { mutableStateOf(SectionsTab.Recents) }
    var sliding by remember { mutableStateOf(false) }
    var startersGeneration by remember { mutableIntStateOf(0) }
    val reducedMotion = AgiTheme.reducedMotion
    val effectiveTab = if (hasStarters) tab else SectionsTab.Recents

    val resources = LocalContext.current.resources
    val moreLabel: (Int) -> String = remember(resources) {
        { count -> resources.getQuantityString(R.plurals.chat_more_starters, count, count) }
    }

    LaunchedEffect(effectiveTab) {
        if (sliding) {
            if (reducedMotion) {
                sliding = false
            } else {
                delay(SECTIONS_SLIDE_MS.toLong())
                sliding = false
            }
        }
    }

    fun select(next: SectionsTab) {
        if (next == effectiveTab) return
        // Раскрытие подсказок не должно переживать возврат на недавние и следующий заход.
        if (effectiveTab == SectionsTab.Starters && next == SectionsTab.Recents) {
            startersGeneration++
        }
        if (!reducedMotion) sliding = true
        tab = next
    }

    val panelShape = RoundedCornerShape(SECTIONS_PANEL_RADIUS)
    val interactive = !sliding
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(panelShape)
            .background(colors.surface.copy(alpha = SECTIONS_GLASS_ALPHA))
            .border(1.dp, colors.hairline, panelShape)
            .padding(AgiTheme.spacing.md),
        verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.md),
    ) {
        if (hasStarters) {
            SectionsSwitch(
                selected = effectiveTab,
                enabled = interactive,
                onSelect = ::select,
            )
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            val content: @Composable (SectionsTab) -> Unit = { current ->
                SectionsContent(
                    tab = current,
                    interactive = interactive,
                    recentSessions = recentSessions,
                    hasMoreSessions = hasMoreSessions,
                    sessionsLoading = sessionsLoading,
                    sessionsError = sessionsError,
                    activeSessionId = activeSessionId,
                    drafts = drafts,
                    starters = starters,
                    startersEnabled = startersEnabled,
                    canNavigate = canNavigate,
                    startersGeneration = startersGeneration,
                    moreLabel = moreLabel,
                    onSelectSession = onSelectSession,
                    onShowSessions = onShowSessions,
                    onStarter = onStarter,
                    onHideStarter = onHideStarter,
                    onRetrySessions = onRetrySessions,
                )
            }
            if (reducedMotion) {
                content(effectiveTab)
            } else {
                AnimatedContent(
                    targetState = effectiveTab,
                    transitionSpec = {
                        val direction = if (targetState == SectionsTab.Starters) 1 else -1
                        val spec = tween<IntOffset>(SECTIONS_SLIDE_MS, easing = AgiMotion.standard)
                        val enter = slideInHorizontally(spec) { fullWidth -> fullWidth * direction } +
                            fadeIn(tween(SECTIONS_SLIDE_MS, easing = AgiMotion.standard))
                        val exit = slideOutHorizontally(spec) { fullWidth -> -fullWidth * direction } +
                            fadeOut(tween(SECTIONS_SLIDE_MS, easing = AgiMotion.standard))
                        (enter togetherWith exit).using(SizeTransform(clip = false))
                    },
                    label = "chat-sections",
                ) { current ->
                    content(current)
                }
            }
            if (sliding) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun SectionsContent(
    tab: SectionsTab,
    interactive: Boolean,
    recentSessions: List<ChatSession>,
    hasMoreSessions: Boolean,
    sessionsLoading: Boolean,
    sessionsError: UiText?,
    activeSessionId: String?,
    drafts: Map<String, Draft>,
    starters: List<Starter>,
    startersEnabled: Boolean,
    canNavigate: Boolean,
    startersGeneration: Int,
    moreLabel: (Int) -> String,
    onSelectSession: (String) -> Unit,
    onShowSessions: () -> Unit,
    onStarter: (Starter) -> Unit,
    onHideStarter: (Starter) -> Unit,
    onRetrySessions: () -> Unit,
) {
    when (tab) {
        SectionsTab.Recents -> RecentsPanel(
            recentSessions = recentSessions,
            hasMoreSessions = hasMoreSessions,
            sessionsLoading = sessionsLoading,
            sessionsError = sessionsError,
            activeSessionId = activeSessionId,
            drafts = drafts,
            interactive = interactive,
            canNavigate = canNavigate,
            onSelectSession = onSelectSession,
            onShowSessions = onShowSessions,
            onRetrySessions = onRetrySessions,
        )

        SectionsTab.Starters -> key(startersGeneration) {
            StarterList(
                starters = starters,
                enabled = startersEnabled && interactive,
                onStarter = onStarter,
                onHideStarter = onHideStarter,
                showMoreLabel = moreLabel,
            )
        }
    }
}

@Composable
private fun SectionsSwitch(
    selected: SectionsTab,
    enabled: Boolean,
    onSelect: (SectionsTab) -> Unit,
) {
    val colors = AgiTheme.colors
    val trackShape = RoundedCornerShape(SECTIONS_TAB_RADIUS)
    val sectionsLabel = stringResource(R.string.chat_sections_label)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(colors.surfaceMuted.copy(alpha = SECTIONS_GLASS_ALPHA))
            .padding(2.dp)
            .semantics { contentDescription = sectionsLabel },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        SectionsTabButton(
            text = stringResource(R.string.chat_recent_sessions),
            selected = selected == SectionsTab.Recents,
            enabled = enabled,
            onClick = { onSelect(SectionsTab.Recents) },
            modifier = Modifier.weight(1f),
        )
        SectionsTabButton(
            text = stringResource(R.string.chat_try_starters),
            selected = selected == SectionsTab.Starters,
            enabled = enabled,
            onClick = { onSelect(SectionsTab.Starters) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SectionsTabButton(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val shape = RoundedCornerShape(SECTIONS_TAB_RADIUS)
    Box(
        modifier = modifier
            .height(SECTIONS_TAB_HEIGHT)
            .then(if (selected) Modifier.shadow(2.dp, shape, clip = false) else Modifier)
            .clip(shape)
            .background(if (selected) colors.surface else Color.Transparent, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = AgiTheme.typography.secondary.copy(
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            ),
            color = if (selected) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun RecentsPanel(
    recentSessions: List<ChatSession>,
    hasMoreSessions: Boolean,
    sessionsLoading: Boolean,
    sessionsError: UiText?,
    activeSessionId: String?,
    drafts: Map<String, Draft>,
    interactive: Boolean,
    canNavigate: Boolean,
    onSelectSession: (String) -> Unit,
    onShowSessions: () -> Unit,
    onRetrySessions: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.xs),
    ) {
        when {
            sessionsLoading && recentSessions.isEmpty() -> PanelNote(
                text = stringResource(R.string.sessions_loading),
            )

            sessionsError != null && recentSessions.isEmpty() -> PanelError(
                message = sessionsError.resolve(),
                enabled = interactive,
                onRetry = onRetrySessions,
            )

            else -> {
                recentSessions.take(RECENT_SESSIONS).forEach { session ->
                    key(session.sessionId) {
                        SessionRow(
                            session = session,
                            draft = drafts[session.sessionId],
                            isActive = false,
                            // Пока сообщение в полёте, переход в другую переписку запрещён —
                            // строка должна выглядеть выключенной, а не молча игнорировать тап.
                            enabled = interactive && canNavigate,
                            showPreview = false,
                            onClick = { onSelectSession(session.sessionId) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (recentSessions.size > RECENT_SESSIONS || hasMoreSessions) {
                    SectionsLink(
                        text = stringResource(R.string.chat_show_other_sessions),
                        enabled = interactive,
                        onClick = onShowSessions,
                    )
                }
                if (sessionsError != null) {
                    PanelError(
                        message = sessionsError.resolve(),
                        enabled = interactive,
                        onRetry = onRetrySessions,
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelNote(text: String) {
    Text(
        text = text,
        style = AgiTheme.typography.secondary,
        color = AgiTheme.colors.textSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = AgiTheme.spacing.lg),
    )
}

@Composable
private fun PanelError(
    message: String,
    enabled: Boolean,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = AgiTheme.spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = AgiTheme.typography.secondary,
            color = AgiTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(AgiTheme.spacing.xs))
        SectionsLink(
            text = stringResource(R.string.action_retry),
            enabled = enabled,
            onClick = onRetry,
        )
    }
}

@Composable
private fun SectionsLink(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    Text(
        text = text,
        style = AgiTheme.typography.secondary.copy(fontWeight = FontWeight.Medium),
        color = if (enabled) colors.accentText else colors.textTertiary,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .clip(AgiTheme.shapes.control)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.sm),
    )
}
