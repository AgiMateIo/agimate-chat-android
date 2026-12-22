package ru.agimate.mobile.feature.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.ui.components.AgentAvatar
import ru.agimate.mobile.core.ui.theme.AgiTheme
import kotlin.math.hypot

private val HERO_AVATAR_SIZE = 48.dp
private val HERO_AVATAR_RADIUS = 12.dp

/** 36 rem: длинная строка приветствия не растягивается на всю ширину планшета. */
private val HERO_MAX_TEXT_WIDTH = 576.dp
private val HERO_GLOW_BLUR = 24.dp
private val HERO_DOT_STEP = 18.dp
private val HERO_GLOW_SIZE = 200.dp

/**
 * Высота поля героя: пятно 200 dp с размытием и смещениями должно помещаться целиком, а точечная
 * сетка — гаснуть к краям поля, а не обрываться по границе текста.
 */
private val HERO_MIN_HEIGHT = 280.dp

/** На API 26–30 blur недоступен — пятно шире и мягче за счёт самих радиальных градиентов. */
private val HERO_GLOW_FALLBACK_SIZE = 320.dp

/**
 * Герой экрана нового чата: аватар, приветствие и мягкое цветовое пятно с точечной сеткой позади.
 *
 * Приветствие — не пузырь и не сообщение: в ленту оно не попадает, а живёт только над пустым
 * чатом. Переносы строк сохраняются как есть.
 */
@Composable
fun ChatIntro(
    agentName: String,
    greeting: String?,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = HERO_MIN_HEIGHT)
            .padding(horizontal = AgiTheme.spacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        HeroBackdrop(modifier = Modifier.matchParentSize())
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = AgiTheme.spacing.lg),
        ) {
            AgentAvatar(
                name = agentName,
                size = HERO_AVATAR_SIZE,
                cornerRadius = HERO_AVATAR_RADIUS,
            )
            if (!greeting.isNullOrBlank()) {
                Spacer(Modifier.height(AgiTheme.spacing.md))
                Text(
                    text = greeting,
                    style = AgiTheme.typography.body.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = HERO_MAX_TEXT_WIDTH),
                )
            }
        }
    }
}

@Composable
private fun HeroBackdrop(modifier: Modifier = Modifier) {
    val colors = AgiTheme.colors
    val blurAvailable = LocalPlatformCapabilities.current.blurEffects
    Box(modifier = modifier.clipToBounds()) {
        HeroDotGrid(modifier = Modifier.matchParentSize())
        val blobSize = if (blurAvailable) HERO_GLOW_SIZE else HERO_GLOW_FALLBACK_SIZE
        val alpha = if (blurAvailable) 0.45f else 0.26f
        val blurModifier = if (blurAvailable) Modifier.blur(HERO_GLOW_BLUR) else Modifier
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(x = (-64).dp, y = (-12).dp)
                .size(blobSize)
                .then(blurModifier)
                .background(
                    Brush.radialGradient(
                        colors = listOf(colors.aurora.copy(alpha = alpha), Color.Transparent),
                    ),
                    CircleShape,
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(x = 64.dp, y = 12.dp)
                .size(blobSize)
                .then(blurModifier)
                .background(
                    Brush.radialGradient(
                        colors = listOf(colors.glow.copy(alpha = alpha), Color.Transparent),
                    ),
                    CircleShape,
                ),
        )
    }
}

/** Точечная сетка с шагом 18 dp, гаснущая к краям радиальной маской. */
@Composable
private fun HeroDotGrid(modifier: Modifier = Modifier) {
    val dotColor = AgiTheme.colors.textTertiary
    Canvas(modifier = modifier) {
        val step = HERO_DOT_STEP.toPx()
        if (step <= 0f || size.width <= 0f || size.height <= 0f) return@Canvas
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxRadius = hypot(size.width / 2f, size.height / 2f).coerceAtLeast(1f)
        val dotRadius = 1.dp.toPx()
        var x = center.x % step
        while (x <= size.width) {
            var y = center.y % step
            while (y <= size.height) {
                val distance = hypot(x - center.x, y - center.y)
                val fade = (1f - distance / maxRadius).coerceIn(0f, 1f)
                if (fade > 0.02f) {
                    drawCircle(
                        color = dotColor.copy(alpha = 0.4f * fade),
                        radius = dotRadius,
                        center = Offset(x, y),
                    )
                }
                y += step
            }
            x += step
        }
    }
}
