package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.agimate.mobile.shared.generated.resources.*
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.data.views.ToolCallDescriptor
import ru.agimate.mobile.data.webchat.MessageStream

/** Состояние чата несёт карту inline-вью рядом с лентой: экран читает её из одного `ChatUiState`. */
class ChatUiStateTest {

    @Test
    fun `inline views start empty and survive a copy`() {
        val state = ChatUiState()

        assertEquals(InlineViewsState(), state.inlineViews)

        val descriptor = ToolCallDescriptor("c1", "show_memory", "k1", "ui://v")
        val updated = state.copy(
            inlineViews = state.inlineViews.copy(overrides = mapOf("c1" to descriptor)),
        )

        assertEquals(descriptor, updated.inlineViews.overrides["c1"])
        assertEquals(InlineViewsState(), state.inlineViews)
    }

    private fun attachment(
        fileId: String? = "f1",
        uploading: Boolean = false,
        error: UiText? = null,
    ) = PendingAttachment(
        localId = "l1",
        name = "a.png",
        mime = "image/png",
        sizeBytes = 10,
        source = null,
        fileId = fileId,
        uploading = uploading,
        error = error,
    )

    private fun ready() = ChatUiState(agentId = "a1", activeSessionId = "s1", input = "hi")

    @Test
    fun `canSend requires every attachment to be ready`() {
        val uploading = ready().copy(attachments = listOf(attachment(uploading = true)))
        val errored = ready().copy(attachments = listOf(attachment(error = uiText("boom"))))
        val noFileId = ready().copy(attachments = listOf(attachment(fileId = null)))
        val allReady = ready().copy(
            input = "",
            attachments = listOf(attachment(), attachment(fileId = "f2")),
        )

        assertFalse("загрузка ещё идёт", uploading.canSend)
        assertFalse("загрузка упала", errored.canSend)
        assertFalse("файл ещё не на сервере", noFileId.canSend)
        assertTrue("текст не нужен, если вложения готовы", allReady.canSend)
    }

    @Test
    fun `draft without a known agent cannot send`() {
        val draftNoAgent = ChatUiState(activeSessionId = null, agentId = null, input = "hi")
        val draftWithAgent = ChatUiState(activeSessionId = null, agentId = "a1", input = "hi")
        val sessionNoAgent = ChatUiState(activeSessionId = "s1", agentId = null, input = "hi")

        assertFalse(draftNoAgent.canSend)
        assertTrue(draftWithAgent.canSend)
        assertTrue(sessionNoAgent.canSend)
        assertFalse(ready().copy(sending = true).canSend)
        assertFalse(ready().copy(closed = true).canSend)
        assertFalse(ready().copy(agentEnabled = false).canSend)
    }

    @Test
    fun `canSendStarter follows the same gates without input`() {
        val base = ChatUiState(agentId = "a1")

        assertTrue(base.canSendStarter)
        assertFalse(base.copy(sending = true).canSendStarter)
        assertFalse(base.copy(closed = true).canSendStarter)
        assertFalse(base.copy(agentEnabled = false).canSendStarter)
        assertFalse(base.copy(agentId = null, activeSessionId = null).canSendStarter)
        assertTrue(base.copy(agentId = null, activeSessionId = "s1").canSendStarter)
    }

    @Test
    fun `canNavigateAway is blocked only while sending`() {
        assertTrue(ChatUiState().canNavigateAway)
        assertFalse(ChatUiState(sending = true).canNavigateAway)
    }

    @Test
    fun `composerBlockedReason reports closed before agent disabled`() {
        val closed = ChatUiState(closed = true)
        val closedAndDisabled = ChatUiState(closed = true, agentEnabled = false)
        val disabled = ChatUiState(agentEnabled = false)

        assertEquals(uiText(Res.string.chat_composer_closed), closed.composerBlockedReason)
        assertEquals(uiText(Res.string.chat_composer_closed), closedAndDisabled.composerBlockedReason)
        assertEquals(uiText(Res.string.chat_composer_agent_disabled), disabled.composerBlockedReason)
        assertNull(ChatUiState().composerBlockedReason)
    }

    @Test
    fun `canStop is true only while running and not stopping`() {
        assertFalse(ChatUiState().canStop)
        assertFalse(ChatUiState(stopping = true).canStop)
        assertFalse(ChatUiState(isRunning = true, stopping = true).canStop)
        assertTrue(ChatUiState(isRunning = true).canStop)
    }

    @Test
    fun `isDraft follows the active session id`() {
        assertTrue(ChatUiState().isDraft)
        assertFalse(ChatUiState(activeSessionId = "s1").isDraft)
    }

    @Test
    fun `requestStop sets stopping idempotently`() {
        val stopped = ChatUiState().requestStop()

        assertTrue(stopped.stopping)
        assertEquals(stopped, stopped.requestStop())
    }

    @Test
    fun `cancelAnswered zero clears stopping and running while a positive count keeps them`() {
        val running = ChatUiState(isRunning = true, stopping = true)

        val nothingCancelled = running.cancelAnswered(0)
        assertFalse(nothingCancelled.stopping)
        assertFalse(nothingCancelled.isRunning)

        val cancelled = running.cancelAnswered(2)
        assertTrue(cancelled.stopping)
        assertTrue(cancelled.isRunning)
    }

    @Test
    fun `stopFailed clears stopping and reports the error`() {
        val error = uiText("stop failed")

        val failed = ChatUiState(stopping = true).stopFailed(error)

        assertFalse(failed.stopping)
        assertEquals(error, failed.sendError)
    }

    @Test
    fun `onLiveStream updates running and stopping state`() {
        val waiting = ChatUiState(isRunning = false, stopping = true)

        val progress = waiting.onLiveStream(MessageStream.PROGRESS)
        assertTrue(progress.isRunning)
        assertTrue("ожидание остановки не снимает долгий поток", progress.stopping)

        val answer = waiting.onLiveStream(MessageStream.ANSWER)
        assertFalse(answer.isRunning)
        assertFalse(answer.stopping)

        val error = waiting.onLiveStream(MessageStream.ERROR)
        assertFalse(error.isRunning)
        assertFalse(error.stopping)

        assertEquals(waiting, waiting.onLiveStream(MessageStream.NONE))
    }
}
