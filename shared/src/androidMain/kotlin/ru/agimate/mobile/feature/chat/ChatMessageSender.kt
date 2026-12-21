package ru.agimate.mobile.feature.chat

import kotlinx.coroutines.CancellationException
import ru.agimate.mobile.core.network.ApiException
import ru.agimate.mobile.core.network.toApiException
import ru.agimate.mobile.data.drafts.DraftGate
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.data.webchat.ChatSession
import ru.agimate.mobile.data.webchat.WebchatRepository

/**
 * Итог одной отправки.
 *
 * [Failed] несёт [Failed.finalKey] — ключ, под которым черновик обязан лежать после неудачи:
 * ключ агента, если сессию создать не успели, и id созданной сессии, если отправка упала уже в ней.
 */
sealed interface SendOutcome {
    data class Sent(val session: ChatSession?, val messageId: String) : SendOutcome

    data class Failed(
        val session: ChatSession?,
        val error: ApiException,
        val finalKey: String,
    ) : SendOutcome
}

/**
 * Отправка сообщения с ленивым созданием сессии.
 *
 * Сессия создаётся только в момент первой отправки из нового чата — и до неё черновик живёт под
 * ключом агента. Поэтому у композера и подсказки разные правила касания черновика: композер
 * очищается перед сетью, а подсказка его не трогает, но при создании сессии переносит набранное
 * на ключ новой сессии, чтобы загрузки вложений доехали за черновиком.
 *
 * `agentId` необязателен: у существующей сессии он может быть неизвестен (вход по пушу без
 * агента), а нужен только для создания новой — тогда его обязательность проверяет [send].
 */
class ChatMessageSender(
    private val repository: WebchatRepository,
    private val drafts: DraftGate,
) {
    suspend fun send(
        activeSessionId: String?,
        agentId: String?,
        draftKey: String,
        text: String?,
        attachments: List<PendingAttachment>,
        fromComposer: Boolean,
        onSessionCreated: suspend (ChatSession) -> Unit,
    ): SendOutcome {
        // Проверяем до любых побочных эффектов: ошибка вызова не должна стирать черновик.
        val createAgentId = if (activeSessionId == null) {
            checkNotNull(agentId) { "agentId is required to start a session" }
        } else {
            null
        }
        if (fromComposer) drafts.clear(draftKey)

        var session: ChatSession? = null
        var finalKey = draftKey
        return try {
            val sessionId = activeSessionId ?: run {
                val created = repository.startSession(checkNotNull(createAgentId))
                session = created
                finalKey = created.sessionId
                if (!fromComposer) drafts.move(draftKey, created.sessionId)
                onSessionCreated(created)
                created.sessionId
            }
            finalKey = sessionId
            val response = repository.send(
                sessionId = sessionId,
                text = text,
                fileIds = attachments.mapNotNull { it.fileId },
            )
            SendOutcome.Sent(session = session, messageId = response.messageId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            SendOutcome.Failed(session = session, error = e.toApiException(), finalKey = finalKey)
        }
    }
}
