package ru.agimate.mobile.feature.files

import io.ktor.client.HttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import ru.agimate.mobile.core.files.HtmlPreviewState
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.MockHandler
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.capturedRequests
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.platform.CachedFile
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.files.FilesApi
import ru.agimate.mobile.data.files.FilesRepository
import ru.agimate.mobile.data.files.StoredFile
import ru.agimate.mobile.testing.FakeCachedFile
import ru.agimate.mobile.testing.FakeFileStore
import ru.agimate.mobile.testing.InMemorySettingsStore
import ru.agimate.mobile.testing.RecordingExternalActions
import ru.agimate.mobile.testing.testAppConfig
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Загрузка HTML из «Файлов»: файл скачивается в кэш и отдаётся предпросмотру, а не системному
 * приложению; ошибка остаётся в оверлее с повтором, закрытие отменяет опоздавший результат.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FilesViewModelTest {

    private lateinit var client: HttpClient
    private lateinit var repository: FilesRepository
    private lateinit var origins: OriginProvider

    private var handler: MockHandler = { jsonResponse(PAGE) }
    private val fileStore = FakeFileStore()
    private val externalActions = RecordingExternalActions()

    @BeforeTest
    fun setUp() {
        client = mockClient({ request -> handler(this, request) })
        repository = FilesRepository(FilesApi(client))
        origins = OriginProvider(InMemorySettingsStore(), testAppConfig())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = FilesViewModel(repository, fileStore, externalActions, origins)

    private suspend fun loadedViewModel(): Pair<FilesViewModel, StoredFile> {
        val vm = viewModel()
        vm.scope(FilesScope.All)
        val state = vm.state.first { !it.loading }
        return vm to state.files.single()
    }

    private fun requests() = capturedRequests(client)

    @Test
    fun `html file opens in preview instead of external actions`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        fileStore.onCache = { FakeCachedFile("cached:${it.url}") }
        val (vm, file) = loadedViewModel()

        vm.openHtml(file)
        assertEquals(HtmlPreviewState.Loading("report.html"), vm.state.value.htmlPreview)

        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Ready(
                "report.html",
                FakeCachedFile("cached:${origins.fileUrl("/files/f")}"),
                "text/html",
            ),
            vm.state.value.htmlPreview,
        )
        assertEquals(emptyList(), externalActions.openedFiles)

        vm.closeHtmlPreview()
        assertNull(vm.state.value.htmlPreview)
        // Список остаётся на месте: предпросмотр — слой поверх него.
        assertEquals(listOf("f-1"), vm.state.value.files.map { it.id })
    }

    @Test
    fun `html preview failure is shown in preview state and retry reloads fresh link`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var attempts = 0
        fileStore.onCache = {
            if (attempts++ == 0) throw ApiException.NotFound(uiText("gone"))
            FakeCachedFile("cached:${it.url}")
        }
        val (vm, file) = loadedViewModel()

        vm.openHtml(file)
        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Failed("report.html", uiText("gone")),
            vm.state.value.htmlPreview,
        )
        assertNull(vm.state.value.notice)

        vm.retryHtmlPreview()
        advanceUntilIdle()

        assertNotNull(vm.state.value.htmlPreview as? HtmlPreviewState.Ready)
        assertEquals(emptyList(), externalActions.openedFiles)
    }

    @Test
    fun `forbidden download refreshes the link for html preview`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var listCalls = 0
        handler = {
            if (listCalls++ == 0) jsonResponse(PAGE) else jsonResponse(PAGE_FRESH)
        }
        var attempts = 0
        fileStore.onCache = {
            if (attempts++ == 0) throw ApiException.Forbidden(uiText("forbidden"))
            FakeCachedFile("cached:${it.url}")
        }
        val (vm, file) = loadedViewModel()

        vm.openHtml(file)
        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Ready(
                "report.html",
                FakeCachedFile("cached:${origins.fileUrl("/fresh")}"),
                "text/html",
            ),
            vm.state.value.htmlPreview,
        )
        assertEquals(origins.fileUrl("/fresh"), fileStore.cached[1].url)
        assertEquals("/fresh", vm.state.value.files.single().url)
        assertEquals(emptyList(), externalActions.openedFiles)
    }

    @Test
    fun `html preview retry after fresh link uses the patched url`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var listCalls = 0
        handler = {
            if (listCalls++ == 0) jsonResponse(PAGE) else jsonResponse(PAGE_FRESH)
        }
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
        val (vm, file) = loadedViewModel()

        vm.openHtml(file)
        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Failed("report.html", uiText("gone")),
            vm.state.value.htmlPreview,
        )
        val requestsAfterFailure = requests().size
        assertEquals("/fresh", vm.state.value.files.single().url)

        vm.retryHtmlPreview()
        advanceUntilIdle()

        assertEquals(
            HtmlPreviewState.Ready(
                "report.html",
                FakeCachedFile("cached:${origins.fileUrl("/fresh")}"),
                "text/html",
            ),
            vm.state.value.htmlPreview,
        )
        // Повтор не ходил в листинг за подписью второй раз: адрес уже обновлён.
        assertEquals(requestsAfterFailure, requests().size)
    }

    @Test
    fun `closing html preview cancels late download and does not resurrect it`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        fileStore.onCache = {
            gate.await()
            FakeCachedFile(it.id)
        }
        val (vm, file) = loadedViewModel()

        vm.openHtml(file)
        runCurrent()
        assertEquals(HtmlPreviewState.Loading("report.html"), vm.state.value.htmlPreview)

        vm.closeHtmlPreview()
        assertNull(vm.state.value.htmlPreview)

        gate.complete(Unit)
        advanceUntilIdle()

        assertNull(vm.state.value.htmlPreview)
        assertEquals(emptyList(), externalActions.openedFiles)
    }

    @Test
    fun `second html preview tap during download is ignored`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        fileStore.onCache = {
            gate.await()
            FakeCachedFile(it.id)
        }
        val (vm, file) = loadedViewModel()

        vm.openHtml(file)
        vm.openHtml(file)
        runCurrent()
        assertEquals(1, fileStore.cached.size)

        gate.complete(Unit)
        advanceUntilIdle()

        assertNotNull(vm.state.value.htmlPreview as? HtmlPreviewState.Ready)
        assertEquals(emptyList(), externalActions.openedFiles)
    }

    @Test
    fun `open still hands non html file to external actions`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        fileStore.onCache = { FakeCachedFile("cached:${it.url}") }
        val (vm, file) = loadedViewModel()

        vm.open(file.copy(name = "photo.png", mime = "image/png"))
        advanceUntilIdle()

        assertEquals<List<Pair<CachedFile, String?>>>(
            listOf(FakeCachedFile("cached:${origins.fileUrl("/files/f")}") to "image/png"),
            externalActions.openedFiles,
        )
        assertNull(vm.state.value.htmlPreview)
        // Открытие обычного файла не ходит за свежей подписью: использована ссылка из списка.
        assertEquals(1, requests().size)
    }

    private companion object {
        const val PAGE =
            """{"response":{"content":[{"id":"f-1","name":"report.html","mime":"text/html","size":1,"url":"/files/f","type":"file"}],"number":0,"totalPages":1}}"""
        const val PAGE_FRESH =
            """{"response":{"content":[{"id":"f-1","name":"report.html","mime":"text/html","size":1,"url":"/fresh","type":"file"}],"number":0,"totalPages":1}}"""
    }
}
