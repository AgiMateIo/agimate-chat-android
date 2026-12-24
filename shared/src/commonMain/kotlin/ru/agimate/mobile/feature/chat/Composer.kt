package ru.agimate.mobile.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.share.FileNotice
import ru.agimate.mobile.core.ui.components.Skeleton
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.views.TrackViewSurfaceOverlay
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.shared.generated.resources.*

/** Сколько строк растёт поле ввода; дальше оно скроллится само. */
private const val MAX_COMPOSER_ROWS = 5

/** Радиус стеклянной карточки композера. */
private val COMPOSER_RADIUS = 16.dp

/**
 * Тень стеклянной карточки. Именно dropShadow, а не `Modifier.shadow`: elevation-тень на desktop
 * строит силуэт по области содержимого и просвечивает сквозь полупрозрачный фон прямоугольником
 * поверх текста и кнопок.
 */
private val COMPOSER_SHADOW = Shadow(
    radius = 12.dp,
    color = Color.Black.copy(alpha = 0.12f),
    offset = DpOffset(0.dp, 2.dp),
)

/** Размер текста поля ввода: на телефоне 16 sp. */
private val COMPOSER_TEXT_SIZE = 16.sp

/** Читаемая колонка ленты, нового чата и композера: 48 rem. */
internal val READABLE_COLUMN_MAX = 768.dp

@Composable
internal fun Composer(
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
                    .dropShadow(cardShape, COMPOSER_SHADOW)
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
                    .dropShadow(cardShape, COMPOSER_SHADOW)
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
                    TrackViewSurfaceOverlay(attachMenu)
                    Box {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(AgiTheme.shapes.pill)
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
            .clip(RoundedCornerShape(8.dp))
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
            .clip(AgiTheme.shapes.pill)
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
                .clip(CircleShape)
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
internal fun ChatSkeleton() {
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
