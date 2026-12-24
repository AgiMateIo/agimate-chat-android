package ru.agimate.mobile.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.ui.components.SecondaryButton
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.ui.windowSizeDp
import ru.agimate.mobile.core.views.PlatformViewHost
import ru.agimate.mobile.core.views.ViewCallData
import ru.agimate.mobile.core.views.ViewCsp
import ru.agimate.mobile.core.views.ViewHostContext
import ru.agimate.mobile.shared.generated.resources.*
import kotlin.math.roundToInt

/**
 * Свёрнутая карточка-триггер и её раскрытый кадр.
 *
 * До тапа здесь нет ни данных вызова, ни страницы. Раскрытие — два параллельных запроса в
 * контроллере; пока они едут, место держит заглушка не ниже 320 dp, чтобы лента не прыгала.
 * Свёрнутая карточка остаётся на месте и стоит одну строку.
 *
 * [viewportHeightDp] — доступная элементам высота вьюпорта ленты (без contentPadding), в который
 * должен целиком помещаться элемент карточки (включая зазор [itemGapDp] и заголовок). По ней
 * ограничивается высота кадра: карточка выше вьюпорта никогда не станет полностью видимой, а
 * значит её heavyweight-канвас останется скрытым. `null` — вьюпорт ещё не измерен, действует
 * только ограничение по высоте окна.
 */
@Composable
internal fun InlineViewCard(
    ref: InlineCardRef,
    state: InlineCardState?,
    hostContext: ViewHostContext,
    background: Color,
    viewportHeightDp: Int?,
    itemGapDp: Int,
    onToggle: () -> Unit,
    onFullScreen: () -> Unit,
    onRetry: () -> Unit,
    onCallTool: suspend (String, JsonObject) -> JsonObject,
    onOpenLink: suspend (String) -> String?,
    onRendererGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val phase = state?.phase ?: InlineViewPhase.Collapsed
    val expanded = phase != InlineViewPhase.Collapsed
    val screenHeight = windowSizeDp().height.value.roundToInt()
    val density = LocalDensity.current
    // Сырая просьба страницы: ограничение по вьюпорту применяется при каждой композиции, поэтому
    // уменьшение окна или появление баннера сразу подтягивает высоту кадра, а возврат места —
    // возвращает запрошенную.
    var requestedHeight by remember(ref.toolCallId, state?.revision) {
        mutableDoubleStateOf(INLINE_VIEW_MIN_DP.toDouble())
    }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    val headerHeightDp = if (headerHeightPx > 0) {
        with(density) { headerHeightPx.toDp().value.toInt() }
    } else {
        INLINE_VIEW_HEADER_DP
    }
    val maxContentHeightDp = viewportHeightDp?.let {
        inlineViewContentMaxHeightDp(it, itemGapDp, headerHeightDp)
    }
    val contentHeight = clampInlineViewHeight(
        requested = requestedHeight,
        screenHeightDp = screenHeight,
        maxAvailableHeightDp = maxContentHeightDp ?: Int.MAX_VALUE,
    )
    val fallbackMinHeight = minOf(INLINE_VIEW_MIN_DP, maxContentHeightDp ?: INLINE_VIEW_MIN_DP)
    val shape = AgiTheme.shapes.card

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, colors.hairline, shape)
            .background(colors.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { headerHeightPx = it.height }
                .clickable(onClick = onToggle)
                .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AgiIcons.Window,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(AgiTheme.spacing.sm))
            Text(
                text = ref.descriptor.name,
                style = AgiTheme.typography.action,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    if (expanded) Res.string.chat_view_hide else Res.string.chat_view_show,
                ),
                style = AgiTheme.typography.caption,
                color = colors.textTertiary,
            )
            Icon(
                imageVector = if (expanded) AgiIcons.ExpandLess else AgiIcons.ExpandMore,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
            // Полный экран доступен и из свёрнутой карточки: он сам загружает вызов и страницу,
            // а карточка под ним остаётся свёрнутой.
            IconButton(onClick = onFullScreen) {
                Icon(
                    imageVector = AgiIcons.OpenInNew,
                    contentDescription = stringResource(Res.string.chat_view_full_screen),
                    tint = colors.textTertiary,
                )
            }
        }

        if (expanded) {
            when (phase) {
                InlineViewPhase.Loading ->
                    ViewCardPlaceholder(stringResource(Res.string.views_loading), fallbackMinHeight)
                is InlineViewPhase.AwaitingResult ->
                    ViewCardPlaceholder(stringResource(Res.string.chat_view_waiting), fallbackMinHeight)
                is InlineViewPhase.Ready -> key(state?.revision ?: 0) {
                    PlatformViewHost(
                        content = phase.content.html,
                        policy = ViewCsp.policy(phase.content.externalDomains),
                        hostContext = hostContext,
                        background = background,
                        onCallTool = onCallTool,
                        onOpenLink = onOpenLink,
                        onRendererGone = onRendererGone,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(contentHeight.dp),
                        toolCall = ViewCallData(phase.call.input, phase.call.result),
                        onResize = { requested ->
                            requestedHeight = requested
                        },
                    )
                }
                is InlineViewPhase.Failed -> ViewCardMessage(
                    message = phase.message.resolve(),
                    retry = stringResource(Res.string.action_retry),
                    onRetry = onRetry,
                    minHeightDp = fallbackMinHeight,
                )
                InlineViewPhase.Unavailable -> ViewCardMessage(
                    message = stringResource(Res.string.chat_view_unavailable),
                    retry = null,
                    onRetry = null,
                    minHeightDp = fallbackMinHeight,
                )
                InlineViewPhase.Collapsed -> Unit
            }
        }
    }
}

@Composable
private fun ViewCardPlaceholder(text: String, minHeightDp: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeightDp.dp)
            .padding(AgiTheme.spacing.md),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = AgiTheme.colors.textTertiary,
            )
            Spacer(Modifier.height(AgiTheme.spacing.sm))
            Text(
                text = text,
                style = AgiTheme.typography.caption,
                color = AgiTheme.colors.textTertiary,
            )
        }
    }
}

@Composable
private fun ViewCardMessage(
    message: String,
    retry: String?,
    onRetry: (() -> Unit)?,
    minHeightDp: Int,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeightDp.dp)
            .padding(AgiTheme.spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            style = AgiTheme.typography.caption,
            color = AgiTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (retry != null && onRetry != null) {
            Spacer(Modifier.height(AgiTheme.spacing.sm))
            SecondaryButton(
                text = retry,
                onClick = onRetry,
                modifier = Modifier.widthIn(max = 200.dp),
            )
        }
    }
}

/**
 * Ожидаемая высота заголовка карточки в dp: строка с `IconButton` (минимум 48 dp) и вертикальные
 * отступы 8 + 8 dp. Нужна только до первого измерения заголовка, чтобы первая же раскладка не
 * превысила вьюпорт.
 */
private const val INLINE_VIEW_HEADER_DP = 64

/** Неразрешённый вход: ждём первую страницу списка, из которой правило выберет разговор. */
@Composable
internal fun SessionsLoading() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(Res.string.sessions_loading),
            style = AgiTheme.typography.secondary,
            color = AgiTheme.colors.textSecondary,
        )
    }
}
