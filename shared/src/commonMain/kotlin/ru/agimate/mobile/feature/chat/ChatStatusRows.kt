package ru.agimate.mobile.feature.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.ui.components.SecondaryButton
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Строка шага агента: компактная, слева, без раскрытия.
 *
 * Шагов бывает десяток подряд, и пузырями они превращают ленту в лог — но выбросить их нельзя:
 * человек по ним видит, чем агент занят. Поэтому строка мелкая, курсивная и не отвлекает.
 */
@Composable
internal fun ProgressRow(item: ChatItem.Progress, modifier: Modifier = Modifier) {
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
internal fun DaySeparatorRow(label: UiText, modifier: Modifier = Modifier) {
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
internal fun TypingBubble(modifier: Modifier = Modifier) {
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
internal fun OlderPageError(message: String, onRetry: () -> Unit) {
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
