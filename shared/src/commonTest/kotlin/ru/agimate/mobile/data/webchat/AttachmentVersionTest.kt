package ru.agimate.mobile.data.webchat

import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Агент переписывает файл, не меняя `agf_`: два сообщения с одним id показывают разные версии.
 * Свежая подпись обязана прийти на версию своего сообщения — иначе старое сообщение откроет новое
 * содержимое, и никто этого не заметит.
 */
class AttachmentVersionTest {

    private lateinit var client: HttpClient
    private lateinit var repository: WebchatRepository

    /** Страницы истории, от новых к старым. */
    private var pages: List<String> = emptyList()

    @BeforeTest
    fun setUp() {
        client = mockClient({ request ->
            val page = request.url.parameters["page"]!!.toInt()
            jsonResponse(pages[page])
        })
        repository = WebchatRepository(WebchatApi(client))
    }

    private fun page(number: Int, total: Int, vararg parts: String) = """
        {"response":{"content":[${parts.mapIndexed { i, p -> """{"id":"m-$number-$i","parts":[$p]}""" }.joinToString(",")}],
        "number":$number,"size":50,"totalElements":${total * 50},"totalPages":$total}}
    """

    private fun part(version: Int?, url: String) =
        """{"type":"file","fileId":"agf_1",${version?.let { "\"version\":$it," } ?: ""}"url":"$url"}"""

    @Test
    fun `fresh link is the one signed for the message's own version`() = runTest {
        pages = listOf(
            page(0, 2, part(2, "/files/agf_1?v=2&sig=new")),
            page(1, 2, part(1, "/files/agf_1?v=1&sig=old")),
        )

        assertEquals("/files/agf_1?v=1&sig=old", repository.freshAttachmentUrl("s-1", "agf_1", 1, pages = 2))
        assertEquals("/files/agf_1?v=2&sig=new", repository.freshAttachmentUrl("s-1", "agf_1", 2, pages = 2))
    }

    @Test
    fun `a message from before versions counts as version 1`() = runTest {
        pages = listOf(page(0, 1, part(null, "/files/agf_1?v=1&sig=legacy")))

        assertEquals("/files/agf_1?v=1&sig=legacy", repository.freshAttachmentUrl("s-1", "agf_1", 1, pages = 1))
    }

    @Test
    fun `search stops at the pages the feed has loaded`() = runTest {
        pages = listOf(
            page(0, 3, part(2, "/files/agf_1?v=2")),
            page(1, 3, part(2, "/files/agf_1?v=2")),
            page(2, 3, part(1, "/files/agf_1?v=1")),
        )

        assertNull(repository.freshAttachmentUrl("s-1", "agf_1", 1, pages = 2))
        assertEquals(2, capturedRequests(client).size)
    }
}
