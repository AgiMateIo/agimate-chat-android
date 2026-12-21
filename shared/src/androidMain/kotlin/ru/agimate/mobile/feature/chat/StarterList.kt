package ru.agimate.mobile.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.data.agents.Starter

private const val STARTERS_PREVIEW = 6
private val STARTER_CARD_RADIUS = 12.dp
private val STARTER_HIDE_SIZE = 28.dp

/** Что показать из списка подсказок: первые [shown] и сколько осталось за «Ещё N…». */
data class StarterPreview(val shown: List<Starter>, val rest: Int)

fun starterPreview(
    items: List<Starter>,
    expanded: Boolean,
    preview: Int = STARTERS_PREVIEW,
): StarterPreview {
    if (expanded) return StarterPreview(shown = items, rest = 0)
    val shown = items.take(preview.coerceAtLeast(0))
    return StarterPreview(shown = shown, rest = items.size - shown.size)
}

/**
 * Подсказки пустого чата вертикальным списком: первые шесть карточек, остальные — по раскрытию.
 *
 * Тап по карточке отправляет подсказку как обычное сообщение (когда отправка разрешена). У
 * подсказок навыков есть кнопка скрытия — она видна всегда: длинное нажатие на телефоне не
 * находится глазами, а скрыть чужую подсказку человек должен уметь сразу.
 */
@Composable
fun StarterList(
    starters: List<Starter>,
    enabled: Boolean,
    onStarter: (Starter) -> Unit,
    onHideStarter: (Starter) -> Unit,
    showMoreLabel: @Composable (Int) -> String,
    modifier: Modifier = Modifier,
) {
    if (starters.isEmpty()) return
    val colors = AgiTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val preview = starterPreview(starters, expanded)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AgiTheme.spacing.sm),
    ) {
        preview.shown.forEach { starter ->
            key(starter.key) {
                StarterCard(
                    starter = starter,
                    enabled = enabled,
                    onClick = { onStarter(starter) },
                    onHide = { onHideStarter(starter) },
                )
            }
        }
        if (preview.rest > 0) {
            Text(
                text = showMoreLabel(preview.rest),
                style = AgiTheme.typography.secondary.copy(fontWeight = FontWeight.Medium),
                color = colors.accentText,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AgiTheme.shapes.control)
                    .clickable { expanded = true }
                    .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.sm),
            )
        }
    }
}

@Composable
private fun StarterCard(
    starter: Starter,
    enabled: Boolean,
    onClick: () -> Unit,
    onHide: () -> Unit,
) {
    val colors = AgiTheme.colors
    val shape = RoundedCornerShape(STARTER_CARD_RADIUS)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = starter.text,
                style = AgiTheme.typography.body.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = if (enabled) colors.textPrimary else colors.textTertiary,
            )
            val skill = starter.skillTitle
            if (!skill.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(Res.string.chat_starter_from_skill, skill),
                    style = AgiTheme.typography.caption.copy(fontSize = 12.sp),
                    color = colors.textSecondary,
                )
            }
        }
        if (starter.hideable) {
            Spacer(Modifier.width(AgiTheme.spacing.xs))
            Box(
                modifier = Modifier
                    .size(STARTER_HIDE_SIZE)
                    .clip(CircleShape)
                    .clickable(
                        enabled = enabled,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onHide,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.VisibilityOff,
                    contentDescription = stringResource(Res.string.chat_starter_hide),
                    tint = if (enabled) colors.textTertiary else colors.textTertiary.copy(alpha = 0.5f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
