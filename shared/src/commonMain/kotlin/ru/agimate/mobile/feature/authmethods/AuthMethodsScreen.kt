package ru.agimate.mobile.feature.authmethods

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.ui.components.SecondaryButton
import ru.agimate.mobile.core.ui.components.Skeleton
import ru.agimate.mobile.core.ui.format.LocalTimeFormat
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.ui.theme.backdrop

/**
 * Способы попасть в этот аккаунт — и добавление ещё одного.
 *
 * Круг к провайдеру начинается отсюда, а не из корневой развилки, как вход: вход начинается там,
 * где ViewModel'и ещё нет, а привязка — на живом экране. Браузер открывает ViewModel через
 * платформенный контракт: системный браузер обязателен, у WebView нет его сессии и Google в нём
 * отказывает.
 *
 * Экран открыт и аккаунту в ожидании одобрения: отозвать чужую дверь ему нужно не меньше, чем
 * одобренному, а ждать администратора ради этого — плохой ответ.
 */
@Composable
fun AuthMethodsScreen(onBack: () -> Unit) {
    val colors = AgiTheme.colors
    val viewModel: AuthMethodsViewModel = metroViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    var changing by remember { mutableStateOf(false) }

    if (changing) {
        ChangePasswordScreen(
            onBack = { changing = false },
            onSubmit = { current, new ->
                viewModel.changePassword(current, new) { changing = false }
            },
            busy = state.changing,
            error = state.error?.resolve(),
        )
        return
    }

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
                text = stringResource(Res.string.methods_title),
                style = AgiTheme.typography.title,
                color = colors.textPrimary,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                // Закрываемые сообщения добавляют 8 dp внутри подсветки, остальной контент
                // держит те же 16 dp от края за счёт внешнего отступа.
                .padding(horizontal = AgiTheme.spacing.sm),
        ) {
            if (state.note != null) {
                Text(
                    text = state.note!!.resolve(),
                    style = AgiTheme.typography.secondary,
                    color = colors.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AgiTheme.shapes.control)
                        .clickable(onClick = viewModel::dismissNote)
                        .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.sm),
                )
            }

            if (state.error != null) {
                Text(
                    text = state.error!!.resolve(),
                    style = AgiTheme.typography.secondary,
                    color = colors.danger,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AgiTheme.shapes.control)
                        .clickable(onClick = viewModel::dismissNote)
                        .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.sm),
                )
            }

            if (state.loading) {
                Spacer(Modifier.height(AgiTheme.spacing.md))
                Column(
                    modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.md),
                ) {
                    repeat(3) { Skeleton(modifier = Modifier.fillMaxWidth(), height = 44.dp) }
                }
            } else {
                state.methods.forEach { row ->
                    MethodRowView(
                        row = row,
                        removable = state.removable,
                        onRemove = {
                            if (row.password) viewModel.removePassword() else viewModel.unlink(row)
                        },
                    )
                }

                if (!state.removable) {
                    Text(
                        text = stringResource(Res.string.methods_last_note),
                        style = AgiTheme.typography.caption,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
                    )
                }
            }

            Spacer(Modifier.height(AgiTheme.spacing.xl))

            Text(
                text = stringResource(Res.string.methods_add),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
                modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
            )

            Spacer(Modifier.height(AgiTheme.spacing.sm))

            if (state.linking) {
                Row(
                    modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colors.accent,
                    )
                    Spacer(Modifier.width(AgiTheme.spacing.sm))
                    Text(
                        text = stringResource(Res.string.link_working),
                        style = AgiTheme.typography.secondary,
                        color = colors.textSecondary,
                    )
                }
                Spacer(Modifier.height(AgiTheme.spacing.md))
            }

            Column(
                modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
                verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.md),
            ) {
                // Без браузерного входа привязку через провайдера не предлагаем: она открыла бы
                // браузер, которого нет. Отвязка и действия с паролем остаются.
                if (LocalPlatformCapabilities.current.browserAuth) {
                    state.linkable.forEach { provider ->
                        SecondaryButton(
                            text = stringResource(
                                Res.string.methods_link_provider,
                                stringResource(provider.title),
                            ),
                            enabled = !state.linking,
                            onClick = { viewModel.link(provider) },
                        )
                    }
                }

                // Пароль заводится письмом, а не формой: аккаунт без пароля тем и отличается, что
                // подтвердить право на него нечем, кроме ящика. Слать некуда — кнопки нет.
                if (!state.hasPassword && state.accountEmail != null) {
                    SecondaryButton(
                        text = stringResource(Res.string.methods_add_password),
                        onClick = viewModel::requestPasswordLetter,
                    )
                }

                if (state.hasPassword) {
                    SecondaryButton(
                        text = stringResource(Res.string.methods_change_password),
                        onClick = {
                            // Отказ, оставшийся от прошлого действия, на форме смены пароля читался
                            // бы как отказ этой формы.
                            viewModel.dismissNote()
                            changing = true
                        },
                    )
                }
            }

            Spacer(Modifier.height(AgiTheme.spacing.xl))

            Text(
                text = stringResource(Res.string.methods_letters_note),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
                modifier = Modifier.padding(horizontal = AgiTheme.spacing.sm),
            )

            Spacer(Modifier.height(AgiTheme.spacing.xxl))
        }
    }
}

@Composable
private fun MethodRowView(row: MethodRow, removable: Boolean, onRemove: () -> Unit) {
    val colors = AgiTheme.colors
    val timeFormat = LocalTimeFormat.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.title.resolve(),
                style = AgiTheme.typography.body,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(
                // Привязанный вручную провайдер вправе адреса не сообщать — это не поломка.
                row.email ?: stringResource(Res.string.methods_email_unknown).takeIf { !row.password },
                row.addedAt?.let { stringResource(Res.string.methods_added, timeFormat.dateTime(it)) },
            ).joinToString(" · ")
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = AgiTheme.typography.caption,
                    color = colors.textTertiary,
                )
            }
        }

        if (removable) {
            Spacer(Modifier.width(AgiTheme.spacing.md))
            if (row.busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = colors.textTertiary,
                )
            } else {
                Text(
                    text = stringResource(
                        if (row.password) Res.string.methods_remove_password
                        else Res.string.methods_unlink
                    ),
                    style = AgiTheme.typography.secondary,
                    color = colors.danger,
                    modifier = Modifier
                        .clip(AgiTheme.shapes.control)
                        .clickable(onClick = onRemove)
                        .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.xs),
                )
            }
        }
    }
}
