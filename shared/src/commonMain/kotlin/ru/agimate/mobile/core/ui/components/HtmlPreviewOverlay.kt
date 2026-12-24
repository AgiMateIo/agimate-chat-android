package ru.agimate.mobile.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.files.HtmlPreviewState
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.ui.AgiBackHandler
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.core.ui.text.resolve
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.views.PlatformHtmlPreview
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.action_back
import ru.agimate.mobile.shared.generated.resources.file_opening
import ru.agimate.mobile.shared.generated.resources.files_unnamed
import ru.agimate.mobile.shared.generated.resources.html_preview_browser_failed
import ru.agimate.mobile.shared.generated.resources.html_preview_open_browser
import ru.agimate.mobile.shared.generated.resources.html_preview_render_error

/**
 * Полноэкранный HTML-предпросмотр: шапка с именем файла и «Открыть в браузере», тело —
 * загрузка, ошибка или песочница [PlatformHtmlPreview].
 *
 * Оверлей занимает область экрана-владельца, а не отдельный маршрут: загрузка с повтором и
 * свежей подписью живёт там же, откуда файл открыли. Ошибка рендера пересоздаёт
 * платформенный хост через [renderAttempt]: повтор после сбоя CEF должен начинаться с чистого
 * браузера, а не перерисовывать сломанный. «Открыть в браузере» вызывается только по нажатию;
 * отказ платформы показывается строкой, а не молчанием или падением.
 */
@Composable
fun HtmlPreviewOverlay(
    state: HtmlPreviewState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenInBrowser: suspend (CachedFile, String?) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = AgiTheme.colors
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    // Оверлей живёт поверх смонтированного экрана: снимаем фокус, чтобы скрытые поле поиска и
    // композер не получали ввод с клавиатуры.
    LaunchedEffect(Unit) { focusManager.clearFocus() }

    // Всё привязано к state: новый файл или новый Ready после ретрая загрузки начинает с чистого
    // листа — без старой ошибки рендера и висящего индикатора браузера.
    var renderFailed by remember(state) { mutableStateOf(false) }
    var renderAttempt by remember(state) { mutableStateOf(0) }
    var openingInBrowser by remember(state) { mutableStateOf(false) }
    var browserFailed by remember(state) { mutableStateOf(false) }

    AgiBackHandler(onBack = onBack)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            // Пустое место оверлея не должно пропускать нажатие на скрытый экран под ним.
            .pointerInput(Unit) { detectTapGestures { } },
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
                    .clickable(role = Role.Button, onClick = onBack),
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
                text = state.fileName.ifBlank { stringResource(Res.string.files_unnamed) },
                style = AgiTheme.typography.subtitle,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state is HtmlPreviewState.Ready) {
                val enabled = !openingInBrowser
                Row(
                    modifier = Modifier
                        .clip(AgiTheme.shapes.control)
                        .clickable(enabled = enabled, role = Role.Button) {
                            browserFailed = false
                            openingInBrowser = true
                            scope.launch {
                                val opened = try {
                                    onOpenInBrowser(state.file, state.mime)
                                } catch (cancelled: CancellationException) {
                                    openingInBrowser = false
                                    throw cancelled
                                } catch (_: Throwable) {
                                    false
                                }
                                openingInBrowser = false
                                if (!opened) browserFailed = true
                            }
                        }
                        .padding(horizontal = AgiTheme.spacing.sm, vertical = AgiTheme.spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AgiTheme.spacing.xs),
                ) {
                    if (openingInBrowser) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                    }
                    Text(
                        text = stringResource(Res.string.html_preview_open_browser),
                        style = AgiTheme.typography.action,
                        color = if (enabled) colors.accent else colors.textTertiary,
                        maxLines = 1,
                    )
                }
            }
        }

        if (browserFailed) {
            Text(
                text = stringResource(Res.string.html_preview_browser_failed),
                style = AgiTheme.typography.caption,
                color = colors.danger,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.dangerQuiet)
                    .padding(horizontal = AgiTheme.spacing.screen, vertical = AgiTheme.spacing.sm),
            )
        }

        when (state) {
            is HtmlPreviewState.Loading -> Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.file_opening),
                    style = AgiTheme.typography.body,
                    color = colors.textSecondary,
                )
            }

            is HtmlPreviewState.Failed -> ErrorState(
                message = state.message.resolve(),
                onRetry = onRetry,
                modifier = Modifier.weight(1f),
            )

            is HtmlPreviewState.Ready -> if (renderFailed) {
                ErrorState(
                    message = stringResource(Res.string.html_preview_render_error),
                    onRetry = {
                        renderFailed = false
                        renderAttempt++
                    },
                    modifier = Modifier.weight(1f),
                )
            } else {
                key(renderAttempt) {
                    PlatformHtmlPreview(
                        file = state.file,
                        background = colors.background,
                        modifier = Modifier.weight(1f),
                        onFailed = { renderFailed = true },
                    )
                }
            }
        }
    }
}
