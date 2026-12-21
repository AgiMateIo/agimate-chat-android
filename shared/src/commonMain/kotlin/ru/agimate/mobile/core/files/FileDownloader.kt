package ru.agimate.mobile.core.files

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import okio.Buffer
import okio.Sink
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.FileClient
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.error_file_gone
import ru.agimate.mobile.shared.generated.resources.error_file_link_expired

/**
 * Скачивание вложения отдельным клиентом `FileClient` — без origin, `Authorization` и языка.
 *
 * Ссылка уже подписана, а хранилище на запрос с двумя способами авторизации отвечает отказом.
 * Тело пишется в переданный [Sink] каналами, без буферизации всего файла в памяти; закрывать или
 * нет чужой [Sink] — забота вызывающего.
 */
@SingleIn(AppScope::class)
class FileDownloader @Inject constructor(
    @param:FileClient private val client: HttpClient,
) {
    suspend fun download(url: String, sink: Sink) {
        val response = client.get(url)
        if (response.status.value !in 200..299) {
            response.bodyAsChannel().cancel()
            throw refusal(response.status.value)
        }

        copyResponseBody(response.bodyAsChannel(), sink)
    }

    /**
     * Ссылка на файл подписана и живёт пятнадцать минут, так что отказ здесь почти всегда означает
     * не «нельзя», а «чат открыт давно». Говорить про доступ в этом случае — врать.
     */
    private fun refusal(code: Int): ApiException = when (code) {
        401, 403 -> ApiException.Forbidden(uiText(Res.string.error_file_link_expired), "file link $code")
        404 -> ApiException.NotFound(uiText(Res.string.error_file_gone), "file gone")
        else -> ApiException.of(code, null)
    }
}

/**
 * Копирует тело ответа в [sink] кусками; при сбое записи или чтения канал отменяется, чтобы
 * соединение с телом ответа не осталось занятым. Вынесено из [FileDownloader.download], чтобы
 * отмена проверялась без сети.
 */
internal suspend fun copyResponseBody(channel: ByteReadChannel, sink: Sink) {
    val chunk = ByteArray(COPY_CHUNK_SIZE)
    val buffer = Buffer()
    var completed = false
    try {
        while (true) {
            val read = channel.readAvailable(chunk, 0, chunk.size)
            if (read == -1) {
                completed = true
                break
            }
            if (read > 0) {
                buffer.write(chunk, 0, read)
                sink.write(buffer, buffer.size)
                buffer.clear()
            }
        }
    } finally {
        // Оборванная запись (диск полон, отмена) не должна держать соединение с телом ответа.
        if (!completed) channel.cancel()
    }
}

private const val COPY_CHUNK_SIZE = 8 * 1024
