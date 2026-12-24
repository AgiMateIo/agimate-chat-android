package ru.agimate.mobile.feature.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.files.FileStore
import ru.agimate.mobile.core.files.HtmlPreviewState
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.OriginProvider
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.core.platform.ExternalActions
import ru.agimate.mobile.core.share.FileNotice
import ru.agimate.mobile.core.share.RemoteFile
import ru.agimate.mobile.core.share.SavedTo
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.files.FilesRepository
import ru.agimate.mobile.data.files.StoredFile

data class FilesUiState(
    val files: List<StoredFile> = emptyList(),
    val query: String = "",
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val endReached: Boolean = false,
    val error: UiText? = null,
    val notice: FileNotice? = null,
    /** Список ограничен одной перепиской: пустой экран тогда объясняется иначе. */
    val sessionScoped: Boolean = false,
    /** Открытый HTML-предпросмотр; `null` — оверлей закрыт. */
    val htmlPreview: HtmlPreviewState? = null,
)

/**
 * Что показывает список.
 *
 * Область приходит вызовом, а не из аргументов маршрута: экран файлов открывается **внутри**
 * маршрута переписки, и оба его повода — «посмотреть вложения» и «выбрать файл» — делят один
 * экземпляр [FilesViewModel]. Из аргументов два разных фильтра не достать.
 */
sealed interface FilesScope {
    /** Все файлы пользователя: так список открывают из профиля и когда выбирают файл к отправке. */
    data object All : FilesScope

    /** Вложения одной переписки: присланные человеком, отданные агентом, сделанные инструментом. */
    data class Session(val sessionId: String) : FilesScope
}

/**
 * Файлы пользователя.
 *
 * Область задаётся [scope] и до неё список не грузится: экран один на два повода, и какой из них
 * сейчас, знает только тот, кто его открыл.
 *
 * Фильтр по агенту не используется вовсе. На сервере он значит «связан с агентом» — произвёл файл
 * или видел его, — и такую границу в интерфейсе не объяснить: у переписки есть свой фильтр, точнее
 * и понятнее.
 */
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class FilesViewModel @Inject constructor(
    private val repository: FilesRepository,
    private val store: FileStore,
    private val externalActions: ExternalActions,
    private val origins: OriginProvider,
) : ViewModel() {

    private val _state = MutableStateFlow(FilesUiState())
    val state: StateFlow<FilesUiState> = _state.asStateFlow()

    private var nextPage = 0
    private var listJob: Job? = null
    private var moreJob: Job? = null
    private var fileJob: Job? = null
    private var noticeJob: Job? = null

    /** Файл, открытый в HTML-предпросмотре, и номер его загрузки против опоздавших ответов. */
    private var htmlTarget: StoredFile? = null
    private var htmlGeneration = 0

    private var scope: FilesScope? = null

    /** Файлы, за свежей подписью которых уже ходили ради картинки. */
    private val refreshedImages = mutableSetOf<String>()

    fun fileUrl(url: String): String = origins.fileUrl(url)

    /**
     * Область списка. Первый вызов и загружает экран; повторный с той же областью ничего не делает —
     * иначе поворот экрана перечитывал бы список заново.
     */
    fun scope(value: FilesScope) {
        if (scope == value) return
        scope = value
        _state.update { it.copy(sessionScoped = value is FilesScope.Session) }
        load()
    }

    fun load() {
        restart()
        listJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            fetch(page = 0)
        }
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.loadingMore || current.endReached) return
        // Возврат к первой странице начинается с паузы набора, и всё это время `loading` ещё false.
        // Без этой проверки прокрутка в паузе успевала бы запросить страницу списка, которого через
        // мгновение не станет.
        if (listJob?.isActive == true) return
        moreJob = viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            fetch(page = nextPage)
        }
    }

    /**
     * Остановить всё, что пишет в список.
     *
     * Отдельный слот у догрузки нужен ровно затем, чтобы её доставала отмена. Раньше она уходила в
     * `viewModelScope` напрямую, мимо задачи поиска, и начатый поиск её не касался: страница
     * прежнего списка дописывалась поверх найденного. Совпавший файл, попавший в её диапазон, давал
     * два одинаковых `id` — а ключ у `LazyColumn` на этом экране именно `id`, и повтор роняет экран,
     * а не портит порядок.
     */
    private fun restart() {
        listJob?.cancel()
        moreJob?.cancel()
    }

    /**
     * Поиск идёт на сервер, а не по загруженной странице: файлов может быть больше, чем показано.
     * Пауза перед запросом — чтобы набор слова не стоил десяти запросов; предыдущий поиск при этом
     * отменяется, иначе ответы обгонят друг друга и в списке останется тот, что пришёл последним.
     */
    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value) }
        restart()
        listJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MILLIS)
            _state.update { it.copy(loading = true, error = null) }
            fetch(page = 0)
        }
    }

    /**
     * Удаление раньше срока. Строка уходит сразу: на сервере это простановка срока «сейчас», и
     * возвращать её на место, чтобы через мгновение убрать снова, — только мигание.
     */
    fun delete(file: StoredFile) {
        val before = _state.value.files
        _state.update { it.copy(files = it.files.filterNot { row -> row.id == file.id }) }
        viewModelScope.launch {
            try {
                repository.delete(file.id)
                notice(uiText(Res.string.files_deleted))
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                // Файла и так нет — это успех, а не отказ.
                if (e is ApiException.NotFound) return@launch
                _state.update { it.copy(files = before) }
                notice(e.toApiException().text, failed = true)
            }
        }
    }

    fun open(file: StoredFile) = withFile(file, Res.string.file_opening) { remote ->
        externalActions.openFile(store.cache(remote), remote.mime)
        null
    }

    /**
     * Открыть HTML-файл предпросмотром, а не чужим приложением.
     *
     * Скачивание и повтор на протухшую подпись те же, что у [open], но результат ложится в
     * [FilesUiState.htmlPreview]: системный браузер получает HTML только явным действием из
     * шапки оверлея. Ошибка объясняется в самом предпросмотре, а не общей строкой уведомления.
     */
    fun openHtml(file: StoredFile) {
        if (fileJob?.isActive == true) return
        clearNotice()
        htmlTarget = file
        val generation = ++htmlGeneration
        val name = file.name.orEmpty()
        _state.update { it.copy(htmlPreview = HtmlPreviewState.Loading(name)) }
        fileJob = viewModelScope.launch {
            try {
                withFreshLink(file) { remote ->
                    val cached = store.cache(remote)
                    if (generation == htmlGeneration) {
                        _state.update {
                            it.copy(htmlPreview = HtmlPreviewState.Ready(name, cached, file.mime))
                        }
                    }
                    null
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (generation == htmlGeneration) {
                    _state.update {
                        it.copy(
                            htmlPreview = HtmlPreviewState.Failed(name, e.toApiException().text)
                        )
                    }
                }
            }
        }
    }

    fun retryHtmlPreview() {
        val target = htmlTarget ?: return
        openHtml(target)
    }

    fun closeHtmlPreview() {
        // Отмена и смена поколения: ответ, пришедший после закрытия, не должен воскресить оверлей.
        fileJob?.cancel()
        htmlGeneration++
        htmlTarget = null
        _state.update { it.copy(htmlPreview = null) }
    }

    fun share(file: StoredFile) = withFile(file, Res.string.file_preparing) { remote ->
        externalActions.shareFile(store.cache(remote), remote.mime)
        null
    }

    fun save(file: StoredFile) = withFile(file, Res.string.file_saving) { remote ->
        uiText(
            when (store.save(remote)) {
                SavedTo.GALLERY -> Res.string.file_saved_gallery
                SavedTo.DOWNLOADS -> Res.string.file_saved_downloads
                SavedTo.DOCUMENTS -> Res.string.file_saved_documents
            }
        )
    }

    /** Разрешения на память не дали. Промолчать нельзя: нажатие осталось бы без ответа. */
    fun onSaveDenied() = notice(uiText(Res.string.file_save_denied), failed = true)

    /**
     * Картинка не нарисовалась. Почти всегда это протухшая за пятнадцать минут подпись, а не
     * потерянный доступ, — идём за свежей, и строка перерисуется сама по новому адресу.
     *
     * Загрузчик картинок не сообщает код отказа, поэтому от бесконечного круга спасает только
     * память о том, за какими файлами уже ходили: оборванная сеть иначе гоняла бы перезапрос
     * столько раз, сколько список успеет перерисоваться.
     */
    fun onImageFailed(file: StoredFile) {
        if (!refreshedImages.add(file.id)) return
        viewModelScope.launch {
            val fresh = runCatching { freshUrl(file) }.getOrNull() ?: return@launch
            patchUrl(file.id, fresh)
        }
    }

    private suspend fun fetch(page: Int) {
        try {
            val result = repository.files(sessionId(), _state.value.query, page)
            nextPage = page + 1
            _state.update {
                it.copy(
                    files = if (page == 0) result.items else appendFilesPage(it.files, result.items),
                    loading = false,
                    loadingMore = false,
                    endReached = result.isLast,
                )
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            _state.update {
                it.copy(loading = false, loadingMore = false, error = e.toApiException().text)
            }
        }
    }

    /**
     * Обвязка действий с файлом: всем троим сначала нужно его скачать, и делается это не мгновенно.
     * Адрес берётся в момент действия — подпись живёт минуты, и запомненная давно уже не откроется.
     */
    private fun withFile(
        file: StoredFile,
        progress: StringResource,
        block: suspend (RemoteFile) -> UiText?,
    ) {
        if (fileJob?.isActive == true) return

        fileJob = viewModelScope.launch {
            working(progress)
            try {
                val done = withFreshLink(file, block)
                if (done == null) clearNotice() else notice(done)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                notice(e.toApiException().text, failed = true)
            }
        }
    }

    /**
     * Одна повторная попытка со свежей подписью.
     *
     * `403` на скачивании означает, что список открыт давно: подпись живёт пятнадцать минут. Файл
     * при этом никуда не делся, и говорить человеку про доступ — врать. Отсутствие файла в
     * листинге — вот это уже конец: значит, ушёл по сроку.
     */
    private suspend fun withFreshLink(
        file: StoredFile,
        block: suspend (RemoteFile) -> UiText?,
    ): UiText? {
        val address = file.url?.takeIf { it.isNotBlank() }?.let(origins::fileUrl)
        if (address != null) {
            try {
                return block(file.remote(address))
            } catch (_: ApiException.Forbidden) {
                // Ниже — вторая и последняя попытка.
            }
        }

        val fresh = freshUrl(file) ?: throw ApiException.NotFound(
            uiText(Res.string.error_file_gone),
            "file ${file.id} gone from listing",
        )
        // Строка запоминает новый адрес: следующему действию ходить за ним второй раз незачем.
        patchUrl(file.id, fresh)
        return block(file.remote(origins.fileUrl(fresh)))
    }

    private suspend fun freshUrl(file: StoredFile): String? =
        repository.freshUrl(file.id, sessionId(), file.name)

    private fun patchUrl(fileId: String, url: String) {
        // Повтор предпросмотра после свежей подписи должен идти по уже обновлённому адресу.
        htmlTarget = htmlTarget?.let { if (it.id == fileId) it.copy(url = url) else it }
        _state.update { state ->
            state.copy(
                files = state.files.map { if (it.id == fileId) it.copy(url = url) else it }
            )
        }
    }

    private fun StoredFile.remote(address: String) =
        RemoteFile(id = id, url = address, name = name, mime = mime)

    private fun notice(text: UiText, failed: Boolean = false) {
        noticeJob?.cancel()
        _state.update { it.copy(notice = FileNotice(text, failed)) }
        noticeJob = viewModelScope.launch {
            delay(NOTICE_MILLIS)
            _state.update { it.copy(notice = null) }
        }
    }

    /** Строка о том, что происходит прямо сейчас: она и есть признак работы, гаснуть ей нельзя. */
    private fun working(text: StringResource) {
        noticeJob?.cancel()
        _state.update { it.copy(notice = FileNotice(uiText(text))) }
    }

    private fun clearNotice() {
        noticeJob?.cancel()
        _state.update { it.copy(notice = null) }
    }

    private fun sessionId(): String? = (scope as? FilesScope.Session)?.sessionId

    private companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 300L
        const val NOTICE_MILLIS = 2_500L
    }
}

/**
 * Дописать страницу, не повторив уже показанного.
 *
 * Отменённой догрузки для этого мало. Выборка идёт по смещению, а список живой: файл, добавленный
 * или удалённый на сервере между двумя запросами, сдвигает окно, и пограничная строка приезжает
 * второй раз. Для экрана это не косметика — ключ строки `id`, и повтор роняет `LazyColumn`. То же
 * правило и по той же причине действует в переписке ([ru.agimate.mobile.feature.chat.appendOlderPage]).
 */
fun appendFilesPage(current: List<StoredFile>, page: List<StoredFile>): List<StoredFile> {
    val seen = current.mapTo(mutableSetOf()) { it.id }
    // `add` возвращает false на повторе — значит одной проверкой закрыты оба случая: строка уже на
    // экране и строка, названная дважды внутри самой страницы. Второе тоже бывает: страница
    // собирается на сервере из живой выборки.
    return current + page.filter { seen.add(it.id) }
}
