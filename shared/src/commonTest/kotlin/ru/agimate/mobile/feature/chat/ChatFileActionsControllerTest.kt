package ru.agimate.mobile.feature.chat

import io.ktor.client.HttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.files.HtmlPreviewState
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.share.FileNotice
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.MessageDirection
import ru.agimate.mobile.data.webchat.MessageStream
import ru.agimate.mobile.data.webchat.WebchatApi
import ru.agimate.mobile.data.webchat.WebchatRepository
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.error_file_gone
import ru.agimate.mobile.shared.generated.resources.error_photo_failed
import ru.agimate.mobile.shared.generated.resources.file_copied
import ru.agimate.mobile.shared.generated.resources.file_not_uploaded_yet
import ru.agimate.mobile.shared.generated.resources.file_save_denied
import ru.agimate.mobile.shared.generated.resources.file_saved_documents
import ru.agimate.mobile.shared.generated.resources.file_saved_downloads
import ru.agimate.mobile.shared.generated.resources.file_saved_gallery
import ru.agimate.mobile.testing.FakeCachedFile
import ru.agimate.mobile.testing.FakeFileStore
import ru.agimate.mobile.testing.InMemorySettingsStore
import ru.agimate.mobile.testing.RecordingExternalActions
import ru.agimate.mobile.testing.testAppConfig
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Файловые действия чата: скачивание вложения, повтор со свежей подписью, уведомления и буфер
 * обмена — без ViewModel и Android.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatFileActionsControllerTest {

    private lateinit var client: HttpClient
    private lateinit var repository: WebchatRepository
    private lateinit var origins: OriginProvider

    private var handler: MockHandler = { jsonResponse(HISTORY_WITH_ATTACHMENT) }
    private val fileStore = FakeFileStore()
    private val externalActions = RecordingExternalActions()

    @BeforeTest
    fun setUp() {
        client = mockClient({ request -> handler(this, request) })
        repository = WebchatRepository(WebchatApi(client))
        origins = OriginProvider(InMemorySettingsStore(), testAppConfig())
    }

    private fun requests() = capturedRequests(client)

    private fun controller(
        scope: CoroutineScope,
        actions: RecordingExternalActions = externalActions,
        activeSessionId: () -> String? = { "s-1" },
        nextPage: () -> Int = { 0 },
        onUrlPatched: (String, Int, String) -> Unit = { _, _, _ -> },
    ) = ChatFileActionsController(
        repository = repository,
        files = fileStore,
        externalActions = actions,
        origins = origins,
        scope = scope,
        activeSessionId = activeSessionId,
        nextPage = nextPage,
        onUrlPatched = onUrlPatched,
    )

    @Test
    fun `attachment without fileId reports not uploaded and skips download`() = runTest {
        val controller = controller(this)
        val attachment = Attachment(
            fileId = null,
            mime = "image/png",
            size = 1,
            name = "a.png",
            version = 1,
            url = null,
        )

        controller.openAttachment(attachment)

        assertEquals(
            FileNotice(uiText(Res.string.file_not_uploaded_yet), failed = true),
            controller.noticeState.value,
        )
        assertEquals(emptyList(), fileStore.cached)
        assertEquals(emptyList(), requests())
    }

    @Test
    fun `open attachment caches the file and hands it to external actions`() = runTest {
        fileStore.onCache = { FakeCachedFile("cached:${it.url}") }
        val controller = controller(this)

        controller.openAttachment(attachment)
        advanceUntilIdle()

        assertEquals<List<Pair<CachedFile, String?>>>(
            listOf(FakeCachedFile("cached:${origins.fileUrl("/files/f")}") to "image/png"),
            externalActions.openedFiles,
        )
        assertNull(controller.noticeState.value)
    }

    @Test
    fun `forbidden download retries once with a fresh link and patches the url`() = runTest {
        var attempts = 0
        fileStore.onCache = {
            if (attempts++ == 0) throw ApiException.Forbidden(uiText("forbidden"))
            FakeCachedFile("cached:${it.url}")
        }
        val patched = mutableListOf<Triple<String, Int, String>>()
        val controller = controller(this, onUrlPatched = { id, version, url ->
            patched += Triple(id, version, url)
        })

        controller.openAttachment(attachment)
        advanceUntilIdle()

        assertEquals(listOf(Triple("f-1", 2, "/fresh")), patched)
        assertEquals(origins.fileUrl("/fresh"), fileStore.cached[1].url)
        assertEquals(1, externalActions.openedFiles.size)
    }

    @Test
    fun `file missing from history reports gone`() = runTest {
        handler = { jsonResponse(EMPTY_HISTORY) }
        fileStore.onCache = { throw ApiException.Forbidden(uiText("forbidden")) }
        val controller = controller(this)

        controller.openAttachment(attachment)
        // Не advanceUntilIdle: он домотает виртуальные 4 секунды, и строка уже погасла бы.
        runCurrent()

        assertEquals(
            FileNotice(uiText(Res.string.error_file_gone), failed = true),
            controller.noticeState.value,
        )
        assertEquals(emptyList(), externalActions.openedFiles)
        assertEquals(1, fileStore.cached.size)
    }

    @Test
    fun `second tap during a download is ignored`() = runTest {
        val gate = CompletableDeferred<Unit>()
        fileStore.onCache = {
            gate.await()
            FakeCachedFile(it.id)
        }
        val controller = controller(this)

        controller.openAttachment(attachment)
        controller.openAttachment(attachment)
        runCurrent()
        assertEquals(1, fileStore.cached.size)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, externalActions.openedFiles.size)
    }

    @Test
    fun `html attachment opens in preview instead of external actions`() = runTest {
        fileStore.onCache = { FakeCachedFile("cached:${it.url}") }
        val controller = controller(this)
        val html = attachment.copy(name = "report.html", mime = "text/html")

        controller.openHtmlAttachment(html)
        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Ready(
                "report.html",
                FakeCachedFile("cached:${origins.fileUrl("/files/f")}"),
                "text/html",
            ),
            controller.htmlPreviewState.value,
        )
        assertEquals(emptyList(), externalActions.openedFiles)
        controller.closeHtmlPreview()
        assertNull(controller.htmlPreviewState.value)
    }

    @Test
    fun `html preview failure is shown in preview state and retry succeeds`() = runTest {
        var attempts = 0
        fileStore.onCache = {
            if (attempts++ == 0) throw ApiException.NotFound(uiText("gone"))
            FakeCachedFile("cached:${it.url}")
        }
        val controller = controller(this)
        controller.openHtmlAttachment(attachment.copy(name = "report.html", mime = "text/html"))
        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Failed("report.html", uiText("gone")),
            controller.htmlPreviewState.value,
        )
        // Ошибка загрузки живёт в оверлее; общая строка уведомлений о ней молчит.
        assertNull(controller.noticeState.value)

        controller.retryHtmlPreview()
        advanceUntilIdle()

        assertNotNull(controller.htmlPreviewState.value as? HtmlPreviewState.Ready)
        assertEquals(emptyList(), externalActions.openedFiles)
    }

    @Test
    fun `html preview retry after fresh link uses the patched url`() = runTest {
        var phase = 0
        fileStore.onCache = { remote ->
            when {
                phase == 0 && remote.url == origins.fileUrl("/files/f") -> {
                    phase = 1
                    throw ApiException.Forbidden(uiText("forbidden"))
                }
                phase == 1 -> {
                    phase = 2
                    throw ApiException.NotFound(uiText("gone"))
                }
                remote.url == origins.fileUrl("/fresh") -> FakeCachedFile("cached:${remote.url}")
                else -> throw AssertionError("stale url: ${remote.url}")
            }
        }
        val patched = mutableListOf<Triple<String, Int, String>>()
        val controller = controller(this, onUrlPatched = { id, version, url ->
            patched += Triple(id, version, url)
        })

        controller.openHtmlAttachment(attachment.copy(name = "report.html", mime = "text/html"))
        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Failed("report.html", uiText("gone")),
            controller.htmlPreviewState.value,
        )
        assertEquals(listOf(Triple("f-1", 2, "/fresh")), patched)
        assertEquals(1, requests().size)

        controller.retryHtmlPreview()
        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Ready(
                "report.html",
                FakeCachedFile("cached:${origins.fileUrl("/fresh")}"),
                "text/html",
            ),
            controller.htmlPreviewState.value,
        )
        // Повтор не ходил в историю за подписью второй раз: адрес уже обновлён.
        assertEquals(1, requests().size)
    }

    @Test
    fun `html attachment without fileId reports not uploaded and leaves preview closed`() = runTest {
        val controller = controller(this)
        val html = attachment.copy(fileId = null, name = "report.html", mime = "text/html")

        controller.openHtmlAttachment(html)

        assertEquals(
            FileNotice(uiText(Res.string.file_not_uploaded_yet), failed = true),
            controller.noticeState.value,
        )
        assertNull(controller.htmlPreviewState.value)
        assertEquals(emptyList(), fileStore.cached)
    }

    @Test
    fun `closing html preview cancels late download and does not resurrect it`() = runTest {
        val gate = CompletableDeferred<Unit>()
        fileStore.onCache = {
            gate.await()
            FakeCachedFile(it.id)
        }
        val controller = controller(this)
        val html = attachment.copy(name = "report.html", mime = "text/html")

        controller.openHtmlAttachment(html)
        runCurrent()
        assertEquals(HtmlPreviewState.Loading("report.html"), controller.htmlPreviewState.value)

        controller.closeHtmlPreview()
        assertNull(controller.htmlPreviewState.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertNull(controller.htmlPreviewState.value)
        assertEquals(emptyList(), externalActions.openedFiles)
    }

    @Test
    fun `second html preview tap during download is ignored`() = runTest {
        val gate = CompletableDeferred<Unit>()
        fileStore.onCache = {
            gate.await()
            FakeCachedFile(it.id)
        }
        val controller = controller(this)
        val html = attachment.copy(name = "report.html", mime = "text/html")

        controller.openHtmlAttachment(html)
        controller.openHtmlAttachment(html)
        runCurrent()
        assertEquals(1, fileStore.cached.size)

        gate.complete(Unit)
        advanceUntilIdle()

        assertNotNull(controller.htmlPreviewState.value as? HtmlPreviewState.Ready)
        assertEquals(emptyList(), externalActions.openedFiles)
    }

    @Test
    fun `repeated image failure asks for a fresh link once per file version`() = runTest {
        val patched = mutableListOf<Triple<String, Int, String>>()
        val controller = controller(this, onUrlPatched = { id, version, url ->
            patched += Triple(id, version, url)
        })
        var historyCalls = 0
        handler = {
            if (historyCalls++ == 0) jsonResponse(HISTORY_WITH_ATTACHMENT)
            else jsonResponse(HISTORY_WITH_VERSION_3)
        }

        controller.onImageFailed(attachment)
        controller.onImageFailed(attachment)
        advanceUntilIdle()

        assertEquals(1, requests().size)
        assertEquals(listOf(Triple("f-1", 2, "/fresh")), patched)

        controller.onImageFailed(attachment.copy(version = 3))
        advanceUntilIdle()

        assertEquals(2, requests().size)
        assertEquals(
            listOf(Triple("f-1", 2, "/fresh"), Triple("f-1", 3, "/fresh-3")),
            patched,
        )
    }

    @Test
    fun `copy message shows notice only when clipboard does not confirm itself`() = runTest {
        val controller = controller(this)

        controller.copyMessage(message("hi"))
        runCurrent()

        assertEquals(uiText(Res.string.file_copied), controller.noticeState.value?.text)
        assertEquals(listOf("hi"), externalActions.copied)

        val confirmingActions = RecordingExternalActions(clipboardConfirmsItself = true)
        val confirming = controller(this, actions = confirmingActions)
        confirming.copyMessage(message("hi"))
        runCurrent()

        assertEquals(listOf("hi"), confirmingActions.copied)
        assertNull(confirming.noticeState.value)
    }

    @Test
    fun `notice clears itself after four seconds and is cancelled by a new one`() = runTest {
        val controller = controller(this)

        controller.notice(uiText("one"))
        // Установка синхронная: строка видна сразу, ещё до первой прокрутки диспетчера.
        assertEquals(uiText("one"), controller.noticeState.value?.text)

        runCurrent()
        advanceTimeBy(3_999)
        assertNotNull(controller.noticeState.value)

        controller.notice(uiText("two"))
        advanceTimeBy(3_999)
        assertEquals(uiText("two"), controller.noticeState.value?.text)

        advanceTimeBy(1)
        runCurrent()
        assertNull(controller.noticeState.value)
    }

    @Test
    fun `save attachment maps SavedTo to notice text`() = runTest {
        val controller = controller(this)
        val remote = RemoteFile(
            id = "f-1",
            url = origins.fileUrl("/files/f"),
            name = "a.png",
            mime = "image/png",
            version = 2,
        )

        fileStore.saveResult = SavedTo.GALLERY
        controller.saveAttachment(attachment)
        runCurrent()
        assertEquals(uiText(Res.string.file_saved_gallery), controller.noticeState.value?.text)
        assertEquals(listOf(remote), fileStore.saved)

        fileStore.saveResult = SavedTo.DOWNLOADS
        controller.saveAttachment(attachment)
        runCurrent()
        assertEquals(uiText(Res.string.file_saved_downloads), controller.noticeState.value?.text)

        fileStore.saveResult = SavedTo.DOCUMENTS
        controller.saveAttachment(attachment)
        runCurrent()
        assertEquals(uiText(Res.string.file_saved_documents), controller.noticeState.value?.text)
    }

    @Test
    fun `photo and save denials report failures`() = runTest {
        val controller = controller(this)

        controller.onSaveDenied()
        assertEquals(
            FileNotice(uiText(Res.string.file_save_denied), failed = true),
            controller.noticeState.value,
        )

        controller.onPhotoFailed()
        assertEquals(
            FileNotice(uiText(Res.string.error_photo_failed), failed = true),
            controller.noticeState.value,
        )
    }

    private fun message(text: String): ChatMessage = ChatMessage(
        rowId = null,
        messageId = "m-1",
        direction = MessageDirection.AGENT,
        stream = MessageStream.ANSWER,
        text = text,
        attachments = emptyList(),
        createdAt = null,
    )

    private companion object {
        val attachment = Attachment(
            fileId = "f-1",
            mime = "image/png",
            size = 1,
            name = "a.png",
            version = 2,
            url = "/files/f",
        )

        const val HISTORY_WITH_ATTACHMENT =
            """{"response":{"content":[{"id":"m-1","parts":[{"fileId":"f-1","version":2,"url":"/fresh"}]}],"number":0,"totalPages":1}}"""
        const val HISTORY_WITH_VERSION_3 =
            """{"response":{"content":[{"id":"m-1","parts":[{"fileId":"f-1","version":3,"url":"/fresh-3"}]}],"number":0,"totalPages":1}}"""
        const val EMPTY_HISTORY =
            """{"response":{"content":[],"number":0,"totalPages":0}}"""
    }
}
