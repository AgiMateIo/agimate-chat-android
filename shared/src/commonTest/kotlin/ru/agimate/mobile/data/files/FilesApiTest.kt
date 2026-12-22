package ru.agimate.mobile.data.files

import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Слэш в конце пути значим, как и во всём этом API: `/manage/files/` отдаёт список, а без слэша
 * маршрута нет. Пустой фильтр не должен уезжать в запрос вовсе — сервер трактует его как
 * отсутствие, но полагаться на это незачем.
 */
class FilesApiTest {

    private lateinit var client: HttpClient
    private lateinit var repository: FilesRepository
    private var response: MockHandler = { status(404) }

    @BeforeTest
    fun setUp() {
        client = mockClient({ request -> response(this, request) })
        repository = FilesRepository(FilesApi(client))
    }

    private fun ok(body: String, code: Int = 200) {
        response = { if (code == 200) jsonResponse(body) else status(code, body) }
    }

    private fun target(): String {
        val request = capturedRequests(client).last()
        val query = request.url.encodedQuery
        return request.url.encodedPath + if (query.isEmpty()) "" else "?$query"
    }

    private fun emptyPage() =
        """{"response":{"content":[],"number":0,"size":30,"totalElements":0,"totalPages":0}}"""

    @Test
    fun `listing keeps its trailing slash and drops empty filters`() = runTest {
        ok(emptyPage())
        repository.files(sessionId = "", name = "   ", page = 0, size = 30)
        assertEquals("/control/manage/files/?page=0&size=30", target())
    }

    /** Фильтр по переписке — готовая панель вложений: и присланное, и произведённое в ней. */
    @Test
    fun `filters travel as query parameters`() = runTest {
        ok(emptyPage())
        repository.files(sessionId = "s-1", name = "report", page = 2, size = 30)
        assertEquals(
            "/control/manage/files/?sessionId=s-1&name=report&page=2&size=30",
            target(),
        )
    }

    /**
     * Путь загрузки — общий файловый и **без слэша**: со слэшем это листинг. Вебчатовский
     * `POST /manage/webchat/files` удалён, и вернуться туда нельзя.
     */
    @Test
    fun `upload goes to the shared files endpoint without a trailing slash`() = runTest {
        ok(
            """{"response":{"id":"agf_1","name":"чек.png","type":"image",
                "mime":"image/png","size":3,"url":"/files/agf_1?exp=1&sig=x"}}"""
                .trimIndent().replace("\n", ""),
        )

        val file = repository.upload("чек.png", "image/png", byteArrayOf(1, 2, 3))

        val request = capturedRequests(client).single()
        assertEquals("/control/manage/files", target())
        assertEquals("POST", request.method.value)
        // Ключ ответа — `id`; `fileId` остался только внутри `parts` сообщения.
        assertEquals("agf_1", file.id)
    }

    @Test
    fun `upload names its parts file and origin`() = runTest {
        ok("""{"response":{"id":"agf_1"}}""")
        repository.upload("чек.png", "image/png", byteArrayOf(1, 2, 3), origin = "chat")

        val body = capturedRequests(client).single().bodyText()
        assertTrue(body.contains("""name="file""""), body)
        assertTrue(body.contains("""name="origin""""), body)
        // Метка уезжает голой: префикс `user:` приставляет сервер.
        assertTrue(body.contains("chat"), body)
    }

    @Test
    fun `upload carries the file name and content type`() = runTest {
        ok("""{"response":{"id":"agf_1"}}""")
        repository.upload("чек.png", "image/png", byteArrayOf(1, 2, 3))

        val body = capturedRequests(client).single().bodyText()
        assertTrue(body.contains("""filename="чек.png""""), body)
        assertTrue(body.contains("Content-Type: image/png"), body)
    }

    /**
     * Имя файла приходит от пользователя и не должно ломать заголовок части: кавычка, обратная
     * косая и переводы строк вычищаются или экранируются, чтобы `Content-Disposition` остался
     * одним значением и не породил лишних заголовков.
     */
    @Test
    fun `upload escapes the file name and cannot inject part headers`() = runTest {
        ok("""{"response":{"id":"agf_1"}}""")
        val fileName = "evil\"\r\nX-Injected: 1\\name.txt"
        repository.upload(fileName, "text/plain", byteArrayOf(1))

        val body = capturedRequests(client).single().bodyText()
        val headerBlock = body.substringBefore("\r\n\r\n")
        val headerLines = headerBlock.split("\r\n")

        assertTrue(headerLines.none { it.startsWith("X-Injected:") }, body)
        val disposition = headerLines.single { it.contains("filename=") }
        assertTrue(
            disposition.contains("""filename="evil\"X-Injected: 1\\name.txt""""),
            body,
        )
        assertEquals("evil\"X-Injected: 1\\name.txt", quotedFilenameValue(disposition))
    }

    @Test
    fun `upload without a mime type falls back to octet stream`() = runTest {
        ok("""{"response":{"id":"agf_1"}}""")
        repository.upload("file.bin", null, byteArrayOf(1))

        val body = capturedRequests(client).single().bodyText()
        assertTrue(body.contains("Content-Type: application/octet-stream"), body)
    }

    @Test
    fun `deleting addresses one file`() = runTest {
        ok("""{"response":null}""")
        repository.delete("agf_1")
        val request = capturedRequests(client).single()
        assertEquals("/control/manage/files/agf_1", target())
        assertEquals("DELETE", request.method.value)
    }

    /**
     * Протухшая подпись лечится перезапросом выдачи: ссылка подписывается заново на каждую отдачу.
     * Фильтры сужают поиск, и в запрос уезжают оба.
     */
    @Test
    fun `a fresh link is looked up in the listing`() = runTest {
        ok(
            """{"response":{"content":[
                {"id":"agf_other","url":"/files/agf_other?exp=2&sig=b"},
                {"id":"agf_1","url":"/files/agf_1?exp=2&sig=a"}],
                "number":0,"size":100,"totalElements":2,"totalPages":1}}"""
                .trimIndent().replace("\n", ""),
        )

        val url = repository.freshUrl("agf_1", sessionId = "s-1", name = "чек.png")

        assertEquals("/files/agf_1?exp=2&sig=a", url)
        assertEquals(
            "/control/manage/files/?sessionId=s-1&name=%D1%87%D0%B5%D0%BA.png&page=0&size=100",
            target(),
        )
    }

    /** Файла нет и в листинге — вот это уже не подпись, а ушедший по сроку файл. */
    @Test
    fun `a file missing from the listing has no fresh link`() = runTest {
        ok(emptyPage())
        assertNull(repository.freshUrl("agf_1", sessionId = "s-1"))
        // Пустая страница — последняя, и дальше листать нечего.
        assertEquals(1, capturedRequests(client).size)
    }

    /** Дочитанный до конца листинг — единственное, что даёт право сказать «файла точно нет». */
    @Test
    fun `an exhausted listing without the file means missing`() = runTest {
        ok(emptyPage())
        assertEquals(FilesRepository.Lookup.Missing, repository.locate("agf_1"))
    }

    /**
     * Потолок страниц — не приговор: файл, может быть, лежит дальше. По [FilesRepository.Lookup.Unknown]
     * вложение из черновика удалять нельзя — этим он и отличается от Missing.
     */
    @Test
    fun `a search that hits the page cap says unknown — not missing`() = runTest {
        val responses = ArrayDeque<MockHandler>()
        repeat(5) { page ->
            responses += {
                jsonResponse(
                    """{"response":{"content":[{"id":"agf_other","url":"/files/x"}],
                        "number":$page,"size":100,"totalElements":600,"totalPages":6}}"""
                        .trimIndent().replace("\n", ""),
                )
            }
        }
        response = { request -> responses.removeFirst()(this, request) }

        assertEquals(FilesRepository.Lookup.Unknown, repository.locate("agf_1"))
        // Ровно потолок запросов: сдаться надо после него, а не до и не бесконечно позже.
        assertEquals(5, capturedRequests(client).size)
    }

    /** Разбор `filename="..."` по правилам quoted-string — обратная косая снимает экранирование. */
    private fun quotedFilenameValue(header: String): String {
        val marker = "filename=\""
        val start = header.indexOf(marker).also { require(it >= 0) } + marker.length
        val value = StringBuilder()
        var index = start
        while (index < header.length) {
            val c = header[index]
            when {
                c == '\\' && index + 1 < header.length -> {
                    value.append(header[index + 1])
                    index += 2
                }
                c == '"' -> return value.toString()
                else -> {
                    value.append(c)
                    index++
                }
            }
        }
        error("unterminated filename in: $header")
    }

    @Test
    fun `a row without a name and without a zone in dates still parses`() = runTest {
        ok(
            """
                {"response":{"content":[{"id":"agf_1","name":null,"type":"image",
                "mime":"image/png","size":2048,"agentId":null,"origin":"tool",
                "createdAt":"2026-08-15T16:44:13.310006",
                "expiresAt":"2026-08-22T16:44:13.310006",
                "url":"/files/agf_1?exp=1&sig=x"}],
                "number":0,"size":30,"totalElements":1,"totalPages":1}}
            """.trimIndent().replace("\n", ""),
        )

        val page = repository.files(sessionId = null, name = null, page = 0)
        val file = page.items.single()

        assertNull(file.name)
        assertTrue(file.isImage)
        assertEquals(2048L, file.size)
        // Беззонное время сервер пишет в UTC — на этом стоит весь разбор дат.
        assertEquals(Instant.parse("2026-08-15T16:44:13.310006Z"), file.createdAt)
        assertTrue(page.isLast)
    }
}
