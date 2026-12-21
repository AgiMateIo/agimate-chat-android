package ru.agimate.mobile.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.ui.theme.AgiTheme

/** Читаемая колонка нового чата — 48 rem; на телефоне она занимает всю доступную ширину. */
private val NEW_CHAT_MAX_WIDTH = 768.dp

/**
 * Содержимое нового чата в читаемой колонке, прижатое к низу — к композеру. Если приветствие,
 * подсказки и недавние не влезают в экран, колонка прокручивается.
 */
@Composable
fun EmptyChatColumn(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = NEW_CHAT_MAX_WIDTH)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AgiTheme.spacing.screen, vertical = AgiTheme.spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            content()
        }
    }
}

/** Пустой чат, в котором показывать нечего: ни приветствия, ни подсказок, ни недавних. */
@Composable
fun EmptyChatPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = AgiTheme.spacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(Res.string.chat_no_messages),
            style = AgiTheme.typography.secondary,
            color = AgiTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}
