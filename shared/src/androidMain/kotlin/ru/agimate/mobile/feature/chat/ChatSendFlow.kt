package ru.agimate.mobile.feature.chat

import ru.agimate.mobile.data.drafts.DraftGate
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.MessageDirection
import ru.agimate.mobile.data.webchat.MessageStream
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Одна транзакция отправки: снимок композера, оптимистичный пузырь, ленивое создание сессии и
 * возврат черновика при неудаче.
 *
 * Вынесено из `ChatViewModel` чистым Kotlin поверх [DraftGate], чтобы сценарии без Android
 * проверялись с фейковым хранилищем и настоящим [ChatMessageSender].
 */
class ChatSendFlow(
    private val sender: ChatMessageSender,
    private val drafts: DraftGate,
    private val now: () -> Instant = { Clock.System.now() },
    private val newLocalId: () -> String = { UUID.randomUUID().toString() },
) {
    /**
     * @param text обрезанный текст: пустая строка — `null`, сообщение только из вложений
     * @param attachments снимок вложений на момент отправки; возвращается в черновик при ошибке
     */
    data class PreparedSend(
        val optimistic: ChatMessage,
        val text: String?,
        val attachments: List<PendingAttachment>,
        val draftKey: String,
        val agentId: String?,
        val fromComposer: Boolean,
    )

    /** @param delivered эхо уже пришло в ленту или POST удался — черновик возвращать не нужно. */
    data class SendCompletion(val outcome: SendOutcome, val delivered: Boolean)

    /**
     * Подготовить оптимистичное сообщение и снимок черновика. Побочных эффектов нет: хранилище
     * трогает только сетевой шаг внутри [execute].
     *
     * [activeSessionId] не хранится в снимке: он нужен только [execute], а здесь остаётся частью
     * контракта вызова, повторяющей сигнатуру отправки.
     */
    @Suppress("UNUSED_PARAMETER")
    fun prepare(
        activeSessionId: String?,
        agentId: String?,
        draftKey: String,
        input: String,
        attachments: List<PendingAttachment>,
        fromComposer: Boolean,
    ): PreparedSend {
        val text = input.trim().takeIf { it.isNotEmpty() }
        val optimistic = ChatMessage(
            rowId = null,
            messageId = null,
            direction = MessageDirection.USER,
            stream = MessageStream.NONE,
            text = text,
            attachments = attachments.map {
                Attachment(
                    fileId = it.fileId,
                    mime = it.mime,
                    size = it.sizeBytes,
                    name = it.name,
                    url = null,
                )
            },
            createdAt = now(),
            pending = true,
            localId = newLocalId(),
        )
        return PreparedSend(
            optimistic = optimistic,
            text = text,
            attachments = attachments,
            draftKey = draftKey,
            agentId = agentId,
            fromComposer = fromComposer,
        )
    }

    suspend fun execute(
        prepared: PreparedSend,
        activeSessionId: String?,
        onSessionCreated: suspend (ChatSession) -> Unit,
        isDelivered: (String) -> Boolean,
    ): SendCompletion {
        val outcome = sender.send(
            activeSessionId = activeSessionId,
            agentId = prepared.agentId,
            draftKey = prepared.draftKey,
            text = prepared.text,
            attachments = prepared.attachments,
            fromComposer = prepared.fromComposer,
            onSessionCreated = onSessionCreated,
        )
        // Эхо могло прийти раньше ответа POST: тогда ошибка не повод возвращать черновик.
        val delivered = outcome is SendOutcome.Sent || isDelivered(prepared.optimistic.localId!!)
        return SendCompletion(outcome = outcome, delivered = delivered)
    }

    /**
     * Вернуть снимок после недоставленной ошибки. Подсказка композер не трогала и на ошибке
     * ничего не восстанавливает — её текст живёт только в пузыре до исчезновения.
     */
    fun restore(prepared: PreparedSend, finalKey: String) {
        if (!prepared.fromComposer) return
        drafts.restore(
            key = finalKey,
            agentId = prepared.agentId,
            text = prepared.text.orEmpty(),
            attachments = prepared.attachments,
        )
    }
}
