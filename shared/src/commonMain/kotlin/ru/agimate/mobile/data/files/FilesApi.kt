package ru.agimate.mobile.data.files

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import ru.agimate.mobile.core.network.ApiEnvelope
import ru.agimate.mobile.core.network.ApiJson
import ru.agimate.mobile.core.network.AuthedClient
import ru.agimate.mobile.core.network.PageEnvelope
import ru.agimate.mobile.core.network.envelope
import ru.agimate.mobile.core.network.pageEnvelope
import ru.agimate.mobile.core.network.requestApi
import ru.agimate.mobile.core.network.requestApiContent
import ru.agimate.mobile.core.network.pathSegment

/**
 * Файлы пользователя — единственное место, где они видны списком.
 *
 * Выдаются только свои, дозалитые и непротухшие: тем же условием, по которому файл потом откроется,
 * — листинг не предлагает того, что откажется скачаться. Порядок серверный, от свежих; параметра
 * сортировки нет.
 *
 * **Слэш в конце пути значим**, как и в вебчате: путь, отдающий список, заканчивается слэшем.
 */
@SingleIn(AppScope::class)
class FilesApi @Inject constructor(
    @param:AuthedClient private val client: HttpClient,
) {

    /**
     * Загрузка. **Без слэша на конце** — это создание, а не листинг.
     *
     * Отдаёт то же представление файла, что и листинг, и ключ там `id`. Внутри `parts` сообщения
     * ключ по-прежнему `fileId`: это контракт отправки, он не менялся, и совпадать эти два имени
     * не обязаны — не «причёсывать».
     *
     * Загрузка ничего ни к чему не привязывает: файл лежит в аккаунте, пока его куда-нибудь не
     * приложат. Так и задумано — загрузка предшествует отправке, получателя на этот момент ещё нет.
     *
     * @param fileName имя части `file`, а также имя файла для сервера.
     * @param mime     тип содержимого; без него часть уходит как `application/octet-stream`.
     * @param origin   метка места в интерфейсе, откуда файл пришёл; сохранится как `user:<метка>` и
     *                 вернётся в листинге. Алфавит узкий (`[a-z0-9][a-z0-9_-]{0,31}`), иначе 400:
     *                 колонка общая с серверным провенансом (`telegram:<id>`, `media:<модель>`), и
     *                 префикс `user:` — то, что не даёт загрузке представиться коннектором.
     */
    suspend fun upload(
        fileName: String,
        mime: String?,
        bytes: ByteArray,
        origin: String = "chat",
    ): ApiEnvelope<StoredFileDto> {
        val contentType = mime
            ?.let { runCatching { ContentType.parse(it) }.getOrNull() }
            ?: ContentType.Application.OctetStream
        val content = MultiPartFormDataContent(
            formData {
                append(
                    key = "file",
                    value = bytes,
                    headers = Headers.build {
                        append(HttpHeaders.ContentType, contentType.toString())
                        append(
                            HttpHeaders.ContentDisposition,
                            "filename=\"${quotedFilename(fileName)}\"",
                        )
                    },
                )
                append(key = "origin", value = origin)
            },
        )
        return requestApiContent(
            client = client,
            method = HttpMethod.Post,
            path = "control/manage/files",
            content = content,
            decode = envelope(StoredFileDto.serializer()),
        )
    }

    /**
     * @param sessionId файлы одного разговора — и присланные человеком, и отданные агентом, и
     *                  произведённые инструментом внутри него. Это готовая панель вложений
     *                  переписки.
     * @param name      подстрока имени, регистронезависимо. Файлы без имени — фото из мессенджера,
     *                  сгенерированная картинка — при таком фильтре выпадают целиком: `null` не
     *                  сравнивается ни с чем.
     */
    suspend fun files(
        sessionId: String?,
        name: String?,
        page: Int,
        size: Int,
    ): ApiEnvelope<PageEnvelope<StoredFileDto>> =
        requestApi(
            client = client,
            method = HttpMethod.Get,
            path = "control/manage/files/",
            query = mapOf(
                "sessionId" to sessionId,
                "name" to name,
                "page" to page.toString(),
                "size" to size.toString(),
            ),
            decode = pageEnvelope(StoredFileDto.serializer()),
        )

    /**
     * Удаление раньше срока. На сервере это простановка `expiresAt = now()`, поэтому из выдачи
     * файл пропадает сразу, а ссылки на него в истории переписки перестают открываться — ровно
     * то же, что происходит при истечении срока.
     */
    suspend fun deleteFile(fileId: String): ApiEnvelope<String?> =
        requestApi(
            client = client,
            method = HttpMethod.Delete,
            path = "control/manage/files/${pathSegment(fileId)}",
            decode = { text ->
                ApiJson.decodeFromString(
                    ApiEnvelope.serializer(String.serializer().nullable),
                    text,
                )
            },
        )
}

/**
 * Имя для `filename="..."` в заголовке части multipart.
 *
 * Управляющие символы, и прежде всего CR/LF, вырезаются: иначе имя вклеит в часть собственные
 * заголовки или оборвёт `Content-Disposition`. Обратная косая и кавычка экранируются по правилам
 * quoted-string, чтобы значение осталось одним и разобралось обратно в исходное имя (без
 * управляющих символов).
 */
private fun quotedFilename(fileName: String): String = buildString(fileName.length) {
    for (c in fileName) {
        when {
            c.code < 0x20 || c.code == 0x7F -> Unit
            c == '\\' || c == '"' -> {
                append('\\')
                append(c)
            }
            else -> append(c)
        }
    }
}
