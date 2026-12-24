package ru.agimate.mobile.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.ui.components.AgentAvatar
import ru.agimate.mobile.core.ui.format.LocalTimeFormat
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.views.TrackViewSurfaceOverlay
import ru.agimate.mobile.shared.generated.resources.*

// Модификатор относится только к блоку «аватар + имя», а не ко всей шапке.
@Suppress("ModifierParameter")
@Composable
internal fun ChatHeader(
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
    showBack: Boolean = true,
) {
    val colors = AgiTheme.colors
    val timeFormat = LocalTimeFormat.current
    val capabilities = LocalPlatformCapabilities.current
    var menuOpen by remember { mutableStateOf(false) }
    TrackViewSurfaceOverlay(menuOpen)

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
        if (showBack) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !state.sending, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AgiIcons.ArrowBack,
                    contentDescription = stringResource(Res.string.action_back),
                    tint = if (state.sending) colors.textTertiary else colors.textPrimary,
                )
            }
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(AgiTheme.shapes.control)
                    .then(renameModifier)
                    .padding(horizontal = AgiTheme.spacing.xs, vertical = AgiTheme.spacing.xs),
            ) {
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
                    .clip(CircleShape)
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
