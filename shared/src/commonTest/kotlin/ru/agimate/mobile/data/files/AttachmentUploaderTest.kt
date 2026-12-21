package ru.agimate.mobile.data.files

import io.ktor.client.HttpClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.bodyText
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.network.status
import ru.agimate.mobile.core.platform.UploadSource
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.error_file_too_big
import ru.agimate.mobile.shared.generated.resources.error_file_unreadable
import ru.agimate.mobile.shared.generated.resources.error_upload_rate_limited
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AttachmentUploaderTest {

    private fun uploader(
        client: HttpClient = mockClient({ jsonResponse("""{"response":{"id":"agf_1"}}""") }),
    ): AttachmentUploader = AttachmentUploader(FilesRepository(FilesApi(client)))

    private fun attachment(
        source: UploadSource? = FakeSource(),
        sizeBytes: Long = source?.sizeBytes ?: 0L,
        name: String = source?.name ?: "чек.png",
        mime: String? = source?.mime,
    ) = PendingAttachment(
        localId = "l-1",
        name = name,
        mime = mime,
        sizeBytes = sizeBytes,
        source = source,
    )

    @Test
    fun `describe carries the source metadata into the attachment`() = runTest {
        val source = FakeSource(name = "чек.png", mime = "image/png", sizeBytes = 3)

        val attachment = uploader().describe(source, localId = "l-1")

        assertEquals("l-1", attachment.localId)
        assertEquals("чек.png", attachment.name)
        assertEquals("image/png", attachment.mime)
        assertEquals(3L, attachment.sizeBytes)
        assertEquals(source, attachment.source)
        assertTrue(attachment.uploading)
        assertNull(attachment.fileId)
        assertNull(attachment.error)
        assertTrue(attachment.isImage)
    }

    @Test
    fun `upload sends the source bytes and returns the file id`() = runTest {
        val client = mockClient({ jsonResponse("""{"response":{"id":"agf_1"}}""") })

        val result = uploader(client).upload(attachment())

        assertEquals("agf_1", result.getOrNull())
        val body = capturedRequests(client).single().bodyText()
        assertTrue(body.contains("""name="file""""), body)
        assertTrue(body.contains("""name="origin""""), body)
        assertTrue(body.contains("""filename="чек.png""""), body)
        assertTrue(body.contains("Content-Type: image/png"), body)
    }

    @Test
    fun `a file over 50 MB is refused before reading or sending`() = runTest {
        val source = FakeSource(failOnRead = true)
        val client = mockClient({ jsonResponse("""{"response":{"id":"agf_1"}}""") })

        val result = uploader(client).upload(
            attachment(source, sizeBytes = AttachmentUploader.MAX_FILE_BYTES + 1),
        )

        val error = assertIs<ApiException.BadRequest>(result.exceptionOrNull())
        assertEquals(uiText(Res.string.error_file_too_big), error.text)
        assertTrue(capturedRequests(client).isEmpty())
        assertFalse(source.read)
    }

    @Test
    fun `an attachment without a local source is unreadable`() = runTest {
        val client = mockClient({ jsonResponse("""{"response":{"id":"agf_1"}}""") })

        val result = uploader(client).upload(attachment(source = null))

        val error = assertIs<ApiException.BadRequest>(result.exceptionOrNull())
        assertEquals(uiText(Res.string.error_file_unreadable), error.text)
        assertTrue(capturedRequests(client).isEmpty())
    }

    @Test
    fun `a source that cannot be read is reported as unreadable`() = runTest {
        val client = mockClient({ jsonResponse("""{"response":{"id":"agf_1"}}""") })

        val result = uploader(client).upload(attachment(FakeSource(failOnRead = true)))

        val error = assertIs<ApiException.BadRequest>(result.exceptionOrNull())
        assertEquals(uiText(Res.string.error_file_unreadable), error.text)
        assertTrue(capturedRequests(client).isEmpty())
    }

    @Test
    fun `a rate limit waits and retries once`() = runTest {
        var calls = 0
        val client = mockClient({
            calls++
            if (calls == 1) {
                status(429, """{"error":{"message":"too many"}}""")
            } else {
                jsonResponse("""{"response":{"id":"agf_1"}}""")
            }
        })

        val result = async { uploader(client).upload(attachment()) }
        runCurrent()
        assertEquals(1, calls)

        advanceTimeBy(AttachmentUploader.RATE_LIMIT_PAUSE_MILLIS)
        runCurrent()

        assertEquals("agf_1", result.await().getOrNull())
        assertEquals(2, calls)
        assertEquals(2, capturedRequests(client).size)
    }

    @Test
    fun `a second rate limit exhausts retries`() = runTest {
        val client = mockClient({ status(429, """{"error":{"message":"too many"}}""") })

        val result = async { uploader(client).upload(attachment()) }
        runCurrent()
        advanceTimeBy(AttachmentUploader.RATE_LIMIT_PAUSE_MILLIS)
        runCurrent()

        val error = assertIs<ApiException.RateLimited>(result.await().exceptionOrNull())
        assertEquals(uiText(Res.string.error_upload_rate_limited), error.text)
        assertEquals(2, capturedRequests(client).size)
    }

    @Test
    fun `a bad request is not retried and keeps the server text`() = runTest {
        val client = mockClient({ status(400, """{"error":{"message":"daily limit"}}""") })

        val result = uploader(client).upload(attachment())

        val error = assertIs<ApiException.BadRequest>(result.exceptionOrNull())
        assertEquals(UiText.Raw("daily limit"), error.text)
        assertEquals(1, capturedRequests(client).size)
    }

    private class FakeSource(
        override val name: String = "чек.png",
        override val mime: String? = "image/png",
        override val sizeBytes: Long = 3,
        private val bytes: ByteArray = byteArrayOf(1, 2, 3),
        private val failOnRead: Boolean = false,
    ) : UploadSource {
        var read = false

        override suspend fun readBytes(): ByteArray {
            read = true
            if (failOnRead) throw IllegalStateException("unreadable")
            return bytes
        }
    }
}
