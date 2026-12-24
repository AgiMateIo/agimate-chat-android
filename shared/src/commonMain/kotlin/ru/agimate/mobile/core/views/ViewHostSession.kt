package ru.agimate.mobile.core.views

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * Общая сессия хоста вью: протокол, вызовы тулов и доставка данных инлайн-вызова.
 *
 * Платформенные контроллеры (Android, iOS, desktop) отвечают за движок, мост и выдачу
 * документов, а события моста передают сюда через [onMessage], исходящие сообщения доставляют
 * колбэком [send]. Состояние отправки данных вызова живёт на экземпляр движка, а не на карточку:
 * пересоздание WebView/браузера (поворот, прокрутка списка) обязано отправить `tool-input`
 * заново, иначе страница осталась бы пустой.
 *
 * Сессия держит собственный [SupervisorJob] дочерним к переданному [scope] и отменяет его в
 * [release]; сам переданный скоуп не отменяется — им владеет вызывающая сторона.
 *
 * Потоковая принадлежность: [onMessage], [updateToolCall] и [release] не синхронизированы между
 * собой и должны вызываться с одного потока — UI-потока платформы (главный поток Android/iOS,
 * EDT на desktop). Платформенный мост, который получает события с другого потока (CEF UI-поток на
 * Windows/Linux), обязан перенести их на UI-поток до вызова [onMessage].
 */
class ViewHostSession(
    private val hostContext: ViewHostContext,
    scope: CoroutineScope,
    private val send: (JsonObject) -> Unit,
    private val onCallTool: suspend (String, JsonObject) -> JsonObject,
    /** `null` — ссылка открыта; иначе — текст ошибки для страницы. */
    private val onOpenLink: suspend (String) -> String?,
    private val toolErrorText: suspend (Throwable) -> String,
    private val onResize: (Double) -> Unit = {},
    toolCall: ViewCallData? = null,
) {

    /** Собственный скоуп сессии: [release] отменяет только его, не трогая переданный снаружи. */
    private val sessionScope = CoroutineScope(
        scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]),
    )

    private var callData = toolCall
    private var initialized = false
    private var inputSent = false
    private var lastResult: JsonObject? = null
    private var initialSendDone = false
    private var sendJob: Job? = null

    /** Открытия ссылок по протоколу: ответы странице идут в порядке вызовов. */
    private val linkJobs = mutableListOf<Job>()

    @Volatile
    private var released = false

    /** Событие моста: уже разобранный JSON-объект сообщения страницы. После [release] игнорируется. */
    fun onMessage(message: JsonObject) {
        if (released) return
        // Мост отдаёт уже разобранный объект, а редуктор протокола принимает строку — граница
        // держится там, чтобы разбор вёлся в одном месте и на одном парсере.
        dispatch(ViewProtocol.decode(message.toString(), hostContext))
    }

    /**
     * Данные вызова изменились — например, пришёл `result` у detached-вызова.
     *
     * До первого отправления таймер сам возьмёт свежие данные; после — досылается только
     * изменившийся `tool-result`, без повторного `tool-input`. После [release] игнорируется.
     */
    fun updateToolCall(data: ViewCallData?) {
        if (released) return
        callData = data
        if (data == null || !initialized) return
        if (initialSendDone) {
            sendCallData()
        } else if (sendJob?.isActive != true) {
            scheduleInitialSend()
        }
    }

    /**
     * Отменяет отложенные и текущие операции сессии; после этого [onMessage] и [updateToolCall]
     * ничего не отправляют. Повторный вызов безопасен.
     */
    fun release() {
        if (released) return
        released = true
        sendJob?.cancel()
        sendJob = null
        linkJobs.forEach { it.cancel() }
        linkJobs.clear()
        sessionScope.cancel()
    }

    private fun dispatch(action: ViewAction) {
        when (action) {
            is ViewAction.Reply -> send(action.reply)
            is ViewAction.Call -> callTool(action)
            is ViewAction.OpenLink -> openLink(action)
            ViewAction.Ready -> onInitialized()
            is ViewAction.Resize -> onResize(action.height)
            ViewAction.Ignore -> Unit
        }
    }

    /**
     * Страница инициализировалась — можно отдавать данные вызова.
     *
     * Задержка не формальность: SDK вью регистрирует обработчики `ontoolinput`/`ontoolresult`
     * в эффекте **после** `initialized` (так делает Excalidraw). Отправка в том же тике теряет
     * данные до того, как обработчики появились.
     */
    private fun onInitialized() {
        initialized = true
        if (callData != null) scheduleInitialSend()
    }

    private fun scheduleInitialSend() {
        sendJob?.cancel()
        sendJob = sessionScope.launch {
            delay(INLINE_DATA_DELAY_MS)
            sendCallData()
        }
    }

    /** `tool-input` — один раз; `tool-result` — после него и только при изменении. */
    private fun sendCallData() {
        val data = callData ?: return
        if (!initialized) return
        if (!inputSent) {
            send(ViewProtocol.toolInputNotification(data.input))
            inputSent = true
        }
        val result = data.result
        if (result != null && result != lastResult) {
            send(ViewProtocol.toolResultNotification(result))
            lastResult = result
        }
        initialSendDone = true
    }

    /** Ответ уходит странице в том же порядке, в каком пришёл вызов: свой id у каждого запроса. */
    private fun callTool(action: ViewAction.Call) {
        sessionScope.launch {
            val reply = try {
                ViewProtocol.resultReply(action.id, onCallTool(action.name, action.arguments))
            } catch (cancelled: CancellationException) {
                // Отмена — не ошибка тула: ответ на отменённый вызов никому не нужен.
                throw cancelled
            } catch (error: Throwable) {
                ViewProtocol.errorReply(
                    action.id,
                    ViewProtocol.INTERNAL_ERROR,
                    toolErrorText(error),
                )
            }
            send(reply)
        }
    }

    /**
     * Ссылка из сообщения страницы. Открытие может приостановиться, поэтому ответ уходит из
     * корутины; следующий вызов ждёт предыдущий, чтобы ответы странице шли в порядке запросов.
     */
    private fun openLink(action: ViewAction.OpenLink) {
        linkJobs.removeAll { it.isCompleted }
        val previous = linkJobs.lastOrNull()
        val job = sessionScope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            val failure = onOpenLink(action.url.value)
            val reply = if (failure == null) {
                ViewProtocol.resultReply(action.id, JsonObject(emptyMap()))
            } else {
                ViewProtocol.errorReply(action.id, ViewProtocol.INTERNAL_ERROR, failure)
            }
            send(reply)
        }
        linkJobs += job
        job.start()
    }

    companion object {
        /**
         * Пауза после `initialized`: SDK вью вешает обработчики данных в эффекте после него.
         * В вебе ровно эти же 100 мс.
         */
        const val INLINE_DATA_DELAY_MS = 100L
    }
}
