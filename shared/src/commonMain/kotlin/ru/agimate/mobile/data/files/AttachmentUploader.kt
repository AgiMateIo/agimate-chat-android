package ru.agimate.mobile.data.files

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.getString
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.platform.UploadSource
import ru.agimate.mobile.core.ui.text.uiText

/**
 * Загрузка вложений.
 *
 * Файл кладётся в общее хранилище файлов пользователя, а не в вебчат: своего эндпойнта загрузки у
 * переписки больше нет. Из этого следует, что загруженное вложение остаётся в аккаунте, даже если
 * сообщение так и не отправили, — и находится потом в списке файлов.
 *
 * Ограничения сервера: 50 МБ на файл и 500 МБ в сутки (оба приходят как 400 с числами в тексте),
 * 30 загрузок в минуту (429; заголовка `Retry-After` нет — паузу подбираем сами).
 */
@SingleIn(AppScope::class)
class AttachmentUploader @Inject constructor(
    private val repository: FilesRepository,
) {
    suspend fun describe(source: UploadSource, localId: String): PendingAttachment =
        PendingAttachment(
            localId = localId,
            name = source.name.ifBlank { getString(Res.string.file_default_name) },
            mime = source.mime,
            sizeBytes = source.sizeBytes,
            source = source,
        )

    suspend fun upload(attachment: PendingAttachment): Result<String> {
        return runCatching {
            if (attachment.sizeBytes > MAX_FILE_BYTES) {
                // Читать 200 МБ в память, чтобы получить в ответ 400, незачем.
                throw ApiException.BadRequest(uiText(Res.string.error_file_too_big), "file over limit")
            }
            val source = attachment.source
                ?: throw ApiException.BadRequest(uiText(Res.string.error_file_unreadable), "no local source")
            val bytes = try {
                source.readBytes()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                throw ApiException.BadRequest(uiText(Res.string.error_file_unreadable), "unreadable source")
            }

            try {
                repository.upload(attachment.name, attachment.mime, bytes).id
            } catch (rateLimited: ApiException.RateLimited) {
                // 30 загрузок в минуту; заголовка Retry-After сервер не шлёт, паузу подбираем сами.
                // Одна попытка — дальше это уже не заминка, а разговор с человеком.
                delay(RATE_LIMIT_PAUSE_MILLIS)
                try {
                    repository.upload(attachment.name, attachment.mime, bytes).id
                } catch (_: ApiException.RateLimited) {
                    throw ApiException.RateLimited(
                        uiText(Res.string.error_upload_rate_limited),
                        "upload rate limit, retry exhausted",
                    )
                }
            }
        }
    }

    companion object {
        const val MAX_ATTACHMENTS = 5
        const val MAX_FILE_BYTES = 50L * 1024 * 1024
        const val RATE_LIMIT_PAUSE_MILLIS = 8_000L
    }
}
