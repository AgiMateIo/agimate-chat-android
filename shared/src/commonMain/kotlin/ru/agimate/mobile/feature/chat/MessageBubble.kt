package ru.agimate.mobile.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.ui.components.MarkdownText
import ru.agimate.mobile.core.ui.format.LocalTimeFormat
import ru.agimate.mobile.core.ui.theme.AgiShapes
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.ui.windowSizeDp
import ru.agimate.mobile.core.views.TrackViewSurfaceOverlay
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.MessageStream
import ru.agimate.mobile.shared.generated.resources.*

/** С этой ширины экрана пузыри уже, чтобы строка не растягивалась на планшете. */
private const val WIDE_LAYOUT_DP = 600

@Composable
internal fun MessageBubble(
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
    // Открытое меню — внутриоконный Compose-слой поверх инлайн-вью: канвас CEF должен скрыться,
    // иначе нарисуется над меню и перехватит клики.
    TrackViewSurfaceOverlay(menuOpen)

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

