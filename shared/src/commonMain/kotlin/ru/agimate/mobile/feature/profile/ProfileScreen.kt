package ru.agimate.mobile.feature.profile

import org.jetbrains.compose.resources.StringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.push.PushHealth
import ru.agimate.mobile.core.ui.components.AgentAvatar
import ru.agimate.mobile.core.ui.components.SecondaryButton
import ru.agimate.mobile.core.ui.components.Skeleton
import ru.agimate.mobile.core.ui.format.LocalTimeFormat
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.ui.theme.backdrop

@Composable
fun ProfileScreen(
    state: ProfileUiState,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onAuthMethods: () -> Unit,
    /** Файлы аккаунта. `null` — аккаунт ещё не одобрен, файлов у него взяться неоткуда. */
    onFiles: (() -> Unit)? = null,
    onRevoke: (String) -> Unit,
    onSignOut: () -> Unit,
) {
    val colors = AgiTheme.colors

    // На платформе без пушей (`push = false`) строки про них были бы обещанием того, чего нет.
    val pushAvailable = LocalPlatformCapabilities.current.push

    Column(
        modifier = Modifier
            .fillMaxSize()
            .backdrop()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AgiIcons.ArrowBack,
                    contentDescription = stringResource(Res.string.action_back),
                    tint = colors.textPrimary,
                )
            }
            Spacer(Modifier.width(AgiTheme.spacing.xs))
            Text(
                text = stringResource(Res.string.profile_title),
                style = AgiTheme.typography.title,
                color = colors.textPrimary,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                // Строки-переходы сами добавляют 8 dp внутри подсветки, остальной контент держит
                // те же 16 dp от края за счёт внешнего отступа.
                .padding(horizontal = AgiTheme.spacing.sm),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AgentAvatar(name = state.displayName.ifBlank { state.email.orEmpty() }, size = 52.dp)
                Spacer(Modifier.width(AgiTheme.spacing.md))
                Column {
                    Text(
                        text = state.displayName.ifBlank { stringResource(Res.string.profile_no_name) },
                        style = AgiTheme.typography.subtitle,
                        color = colors.textPrimary,
                    )
                    if (!state.email.isNullOrBlank()) {
                        Text(
                            text = state.email,
                            style = AgiTheme.typography.secondary,
                            color = colors.textSecondary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(AgiTheme.spacing.xxl))

            // Способы входа — первыми: они про аккаунт, а настройки под ними — про телефон.
            NavRow(title = stringResource(Res.string.methods_title), onClick = onAuthMethods)

            // Язык, тема и адрес сервера ушли на свой экран: они принадлежат телефону, а не
            // аккаунту, и нужны ещё до входа — в профиле их было бы не достать.
            NavRow(title = stringResource(Res.string.settings_title), onClick = onSettings)

            if (onFiles != null) {
                NavRow(title = stringResource(Res.string.files_title), onClick = onFiles)
            }

            Spacer(Modifier.height(AgiTheme.spacing.xl))

            Text(
                text = stringResource(Res.string.profile_devices),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
                modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
            )

            Spacer(Modifier.height(AgiTheme.spacing.sm))

            when {
                state.loading -> Column(
                    modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.md),
                ) {
                    repeat(3) {
                        Skeleton(modifier = Modifier.fillMaxWidth(), height = 44.dp)
                    }
                }

                state.devices.isEmpty() -> Text(
                    text = state.error?.resolve() ?: stringResource(Res.string.profile_devices_empty),
                    style = AgiTheme.typography.secondary,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
                )

                else -> Column {
                    state.devices.forEach { device ->
                        DeviceRowView(
                            device = device,
                            pushNote = if (pushAvailable) {
                                pushNote(device, state.pushHealth, state.systemNotificationsAllowed)
                            } else {
                                null
                            },
                            onRevoke = { onRevoke(device.id) },
                        )
                    }
                }
            }

            if (state.error != null && state.devices.isNotEmpty()) {
                Spacer(Modifier.height(AgiTheme.spacing.md))
                Text(
                    text = state.error.resolve(),
                    style = AgiTheme.typography.caption,
                    color = colors.danger,
                    modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
                )
            }

            Spacer(Modifier.height(AgiTheme.spacing.md))

            Text(
                text = stringResource(Res.string.profile_revoke_note),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
                modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
            )

            Spacer(Modifier.height(AgiTheme.spacing.xxl))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(AgiTheme.spacing.screen)
        ) {
            SecondaryButton(text = stringResource(Res.string.action_sign_out), onClick = onSignOut)
        }
    }
}

/** @param ok строка про порядок, а не про поломку — от этого зависит только цвет. */
private data class PushNote(val text: StringResource, val ok: Boolean)

/**
 * Признак «уведомления приходят» показываем строкой, а не списком токенов: записей у живого
 * устройства штатно две-три, и человеку они не говорят ничего — их место в обращении в поддержку.
 *
 * Про своё устройство приложение знает точно, сверив маску с живым токеном SDK; про чужое — только
 * то, что подписка есть. Поэтому «не приходят» утверждается лишь о своей строке.
 */
private fun pushNote(device: DeviceRow, health: PushHealth, systemAllowed: Boolean): PushNote? = when {
    !device.isThisDevice ->
        if (device.notifications) PushNote(Res.string.profile_push_on, ok = true) else null
    // Транспорта нет вовсе (сборка без ключей) — говорить не о чем.
    health == PushHealth.Unknown -> null
    // Отказ в разрешении — нормальный исход, но «уведомления приходят» после него было бы враньём:
    // сервер отправит, а шторка промолчит.
    !systemAllowed -> PushNote(Res.string.profile_push_off_system, ok = false)
    // Токена у транспорта ещё нет: после входа и после ротации SDK отдаёт пустой список несколько
    // секунд. Подписка уедет сама, как только он появится, — «не приходят» здесь пугало бы зря.
    health == PushHealth.Preparing -> PushNote(Res.string.profile_push_preparing, ok = true)
    device.notifications -> PushNote(Res.string.profile_push_on, ok = true)
    else -> PushNote(Res.string.profile_push_off, ok = false)
}

@Composable
private fun DeviceRowView(device: DeviceRow, pushNote: PushNote?, onRevoke: () -> Unit) {
    val colors = AgiTheme.colors
    val timeFormat = LocalTimeFormat.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = device.label.resolve(),
                    style = AgiTheme.typography.body,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (device.isThisDevice) {
                    Spacer(Modifier.width(AgiTheme.spacing.sm))
                    Text(
                        text = stringResource(Res.string.profile_this_device),
                        style = AgiTheme.typography.caption,
                        color = colors.accent,
                    )
                }
            }
            Text(
                text = stringResource(
                    if (device.web) Res.string.profile_kind_browser else Res.string.profile_kind_app
                ) + " · " + timeFormat.dateTime(device.lastSeen),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
            )
            if (pushNote != null) {
                Text(
                    text = stringResource(pushNote.text),
                    style = AgiTheme.typography.caption,
                    color = if (pushNote.ok) colors.textTertiary else colors.warning,
                )
            }
        }

        // Своё устройство отозвать нельзя случайно — для выхода есть отдельная кнопка внизу.
        if (!device.isThisDevice) {
            Spacer(Modifier.width(AgiTheme.spacing.md))
            if (device.revoking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = colors.textTertiary,
                )
            } else {
                Text(
                    text = stringResource(Res.string.profile_disconnect),
                    style = AgiTheme.typography.secondary,
                    color = colors.danger,
                    modifier = Modifier
                        .clip(AgiTheme.shapes.control)
                        .clickable(onClick = onRevoke)
                        .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.xs),
                )
            }
        }
    }
}

/** Строка-переход в профиле: их стало больше одной. */
@Composable
private fun NavRow(title: String, onClick: () -> Unit) {
    val colors = AgiTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AgiTheme.shapes.control)
            .clickable(onClick = onClick)
            .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = AgiTheme.typography.body,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AgiIcons.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}
