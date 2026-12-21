package ru.agimate.mobile.core.files

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import okio.Buffer
import okio.Sink
import okio.Timeout
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.error_file_gone
import ru.agimate.mobile.shared.generated.resources.error_file_link_expired
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FileDownloaderTest {

    private fun downloader(handler: MockHandler) = FileDownloader(mockClient(handler))

    @Test
    fun `bytes reach the sink`() = runTest {
        val downloader = downloader {
            respond(
                "hello, file".encodeToByteArray(),
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/octet-stream"),
            )
        }
        val sink = Buffer()

        downloader.download("https://files.example/agf_1?sig=x", sink)

        assertEquals("hello, file", sink.readUtf8())
    }

    @Test
    fun `a forbidden link reports an expired link`() = runTest {
        val downloader = downloader { status(403) }

        val error = assertFailsWith<ApiException.Forbidden> {
            downloader.download("https://files.example/agf_1", Buffer())
        }
        assertEquals(uiText(Res.string.error_file_link_expired), error.text)
        assertEquals("file link 403", error.message)
    }

    @Test
    fun `401 is the same expired link`() = runTest {
        val downloader = downloader { status(401) }

        val error = assertFailsWith<ApiException.Forbidden> {
            downloader.download("https://files.example/agf_1", Buffer())
        }
        assertEquals(uiText(Res.string.error_file_link_expired), error.text)
    }

    @Test
    fun `a missing file reports it is gone`() = runTest {
        val downloader = downloader { status(404) }

        val error = assertFailsWith<ApiException.NotFound> {
            downloader.download("https://files.example/agf_1", Buffer())
        }
        assertEquals(uiText(Res.string.error_file_gone), error.text)
        assertEquals("file gone", error.message)
    }

    @Test
    fun `a server error keeps its code`() = runTest {
        val downloader = downloader { status(500) }

        val error = assertIs<ApiException.Server>(assertFailsWith<ApiException> {
            downloader.download("https://files.example/agf_1", Buffer())
        })
        assertEquals(500, error.code)
    }

    @Test
    fun `a broken connection stays an io exception`() = runTest {
        val downloader = downloader { throw IOException("cut") }

        assertFailsWith<IOException> {
            downloader.download("https://files.example/agf_1", Buffer())
        }
    }

    @Test
    fun `a failing sink cancels the response body channel`() = runTest {
        val channel = TrackingChannel(ByteReadChannel("file bytes".encodeToByteArray()))
        val failingSink = object : Sink {
            override fun write(source: Buffer, byteCount: Long) {
                throw IOException("disk full")
            }

            override fun flush() = Unit
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }

        val error = assertFailsWith<IOException> {
            copyResponseBody(channel, failingSink)
        }

        assertEquals("disk full", error.message)
        assertTrue(channel.cancelled, "канал ответа должен быть отменён при сбое записи")
    }
}

private class TrackingChannel(
    private val delegate: ByteReadChannel,
) : ByteReadChannel by delegate {
    var cancelled = false

    override fun cancel(cause: Throwable?) {
        cancelled = true
        delegate.cancel(cause)
    }
}
