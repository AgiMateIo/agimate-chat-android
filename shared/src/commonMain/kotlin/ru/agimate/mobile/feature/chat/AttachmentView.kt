package ru.agimate.mobile.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.ui.components.Skeleton
import ru.agimate.mobile.core.ui.components.ViewerImage
import ru.agimate.mobile.core.ui.icons.AgiIcons
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.core.views.TrackViewSurfaceOverlay
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Место под картинку.
 *
 * Ширина одна на все картинки, высота считается из пропорции и подрезается: очень длинный кадр
 * иначе занял бы экран целиком, а очень широкий выродился бы в полоску.
 */
private val IMAGE_WIDTH = 240.dp
private val IMAGE_MIN_HEIGHT = 120.dp
private val IMAGE_MAX_HEIGHT = 320.dp

/** Пока пропорция неизвестна — альбомная: так снято большинство того, что присылают. */
private const val DEFAULT_IMAGE_RATIO = 4f / 3f

/**
 * Пропорции картинок, узнанные при загрузке.
 *
 * Размеров вложения сервер не отдаёт — их нет ни в ответе, ни в хранимых `parts`, — поэтому до
 * первой загрузки высота картинки неизвестна и место под неё резервируется наугад. Дальше
 * пропорция известна, и при возврате в переписку или прокрутке назад лента уже не дёргается.
 *
 * Кеш живёт в процессе и ограничен: картинок за сеанс немного, но расти без предела он не должен.
 * Настоящее лечение — размеры в контракте; тогда этот объект исчезнет.
 */
private object ImageRatios {

    private const val MAX = 128

    private val lock = SynchronizedObject()

    /** Порядок недавности: прочитанный или записанный ключ переезжает в конец. */
    private val ratios = LinkedHashMap<String, Float>()

    operator fun get(fileId: String?): Float? = synchronized(lock) {
        fileId?.let { key ->
            val ratio = ratios.remove(key)
            if (ratio != null) ratios[key] = ratio
            ratio
        }
    }

    operator fun set(fileId: String?, ratio: Float) {
        fileId ?: return
        synchronized(lock) {
            ratios.remove(fileId)
            ratios[fileId] = ratio
            if (ratios.size > MAX) {
                ratios.keys.firstOrNull()?.let { ratios.remove(it) }
            }
        }
    }
}

/**
 * Вложение в пузыре.
 *
 * Картинку открывает тап — просмотрщиком; у файла открывать нечем, и тап показывает, что с ним
 * вообще можно сделать. Долгое нажатие в обоих случаях приводит к одному и тому же меню: это
 * привычный жест, и искать его отдельно для картинок человек не должен.
 */
@Composable
internal fun AttachmentView(
    attachment: Attachment,
    fileUrl: (String) -> String,
    actions: MessageActions,
    onOpenImage: (OpenImage) -> Unit,
) {
    val colors = AgiTheme.colors
    val url = attachment.url?.let(fileUrl)
    var menuOpen by remember { mutableStateOf(false) }
    TrackViewSurfaceOverlay(menuOpen)

    // Пропорцию помним между композициями: место под картинку резервируется до загрузки, и
    // приехавшая картинка не двигает ленту. Первый раз пропорция неизвестна — тогда одна правка
    // высоты на месте, без анимации.
    var ratio by remember(attachment.fileId) {
        mutableFloatStateOf(ImageRatios[attachment.fileId] ?: DEFAULT_IMAGE_RATIO)
    }
    val reserved = (IMAGE_WIDTH / ratio).coerceIn(IMAGE_MIN_HEIGHT, IMAGE_MAX_HEIGHT)

    // Размер запроса привязан к самой большой возможной рамке, а не к текущей. Иначе первый показ
    // декодировал бы картинку под рамку, посчитанную по угаданной пропорции: узнав настоящую,
    // рамка вырастала, а декодированная под старую картинка так и оставалась меньше неё — при
    // следующем заходе та же картинка занимала рамку целиком, и это выглядело как две разные.
    val platform = LocalPlatformContext.current
    val density = LocalDensity.current
    val request = remember(url, platform, density) {
        ImageRequest.Builder(platform)
            .data(url)
            .size(
                width = with(density) { IMAGE_WIDTH.roundToPx() },
                height = with(density) { IMAGE_MAX_HEIGHT.roundToPx() },
            )
            .build()
    }

    Box {
        if (attachment.isImage && url != null) {
            SubcomposeAsyncImage(
                model = request,
                contentDescription = attachment.name,
                contentScale = ContentScale.Fit,
                loading = {
                    Skeleton(
                        modifier = Modifier.fillMaxWidth(),
                        height = reserved,
                        shape = AgiTheme.shapes.card,
                    )
                },
                // Без своей рамки протухшая ссылка схлопывала пузырь в ноль — то же дёрганье,
                // только в обратную сторону.
                error = {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = AgiIcons.BrokenImage,
                            contentDescription = stringResource(Res.string.viewer_load_failed),
                            tint = colors.textTertiary,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                },
                onError = { actions.onImageFailed(attachment) },
                onSuccess = { state ->
                    val measured = state.painter.intrinsicSize
                    if (measured.isSpecified && measured.width > 0f && measured.height > 0f) {
                        val actual = measured.width / measured.height
                        ImageRatios[attachment.fileId] = actual
                        ratio = actual
                    }
                },
                modifier = Modifier
                    .size(width = IMAGE_WIDTH, height = reserved)
                    .background(colors.surfaceMuted, AgiTheme.shapes.card)
                    // Адрес берётся в момент тапа: подпись живёт 15 минут, и запоминать её заранее
                    // значит открыть просмотр по протухшей ссылке.
                    .combinedClickable(
                        onClick = {
                            onOpenImage(OpenImage(ViewerImage(url, attachment.name), attachment))
                        },
                        onLongClick = { menuOpen = true },
                    ),
            )
        } else {
            Row(
                modifier = Modifier
                    .background(colors.surfaceMuted, AgiTheme.shapes.control)
                    .combinedClickable(
                        onClick = { menuOpen = true },
                        onLongClick = { menuOpen = true },
                    )
                    .padding(horizontal = AgiTheme.spacing.md, vertical = AgiTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = AgiIcons.AttachFile,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(AgiTheme.spacing.sm))
                Text(
                    text = attachment.name ?: stringResource(Res.string.chat_attachment_generic),
                    style = AgiTheme.typography.secondary,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            // У картинки «открыть» — это просмотрщик по тапу, и второй раз тем же словом про
            // чужое приложение говорить незачем.
            if (!attachment.isImage) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(Res.string.action_open),
                            style = AgiTheme.typography.body,
                        )
                    },
                    onClick = { menuOpen = false; actions.onOpenFile(attachment) },
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(Res.string.action_save),
                        style = AgiTheme.typography.body,
                    )
                },
                onClick = { menuOpen = false; actions.onSaveFile(attachment) },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(Res.string.action_share),
                        style = AgiTheme.typography.body,
                    )
                },
                onClick = { menuOpen = false; actions.onShareFile(attachment) },
            )
        }
    }
}
