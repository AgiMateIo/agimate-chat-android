package ru.agimate.mobile.feature.chat

import ru.agimate.mobile.core.realtime.WebchatMessagePayload
import ru.agimate.mobile.data.webchat.Attachment
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.MessageDirection
import ru.agimate.mobile.data.webchat.MessageStream
import ru.agimate.mobile.data.webchat.messageErrorFrom
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Живое сообщение из личного канала в строку ленты.
 *
 * `toolCallIds` обязаны доехать: по ним лента находит карточки вью. Потеря поля здесь не видна в
 * пузыре, но оставляет `session.tool_call` без адресата — карточки не появятся до перезагрузки
 * истории.
 */
internal fun liveMessage(
    payload: WebchatMessagePayload,
    now: Instant = Clock.System.now(),
): ChatMessage {
    val stream = MessageStream.parse(payload.stream)
    return ChatMessage(
        rowId = null,
        messageId = payload.messageId,
        direction = MessageDirection.parse(payload.direction),
        stream = stream,
        text = payload.text,
        attachments = payload.parts.orEmpty().map(Attachment::from),
        createdAt = payload.createdAt ?: now,
        toolCallIds = payload.toolCallIds,
        error = messageErrorFrom(payload.error, stream),
    )
}

/**
 * Гасит ли живое сообщение агента бейдж переписки. Только если она действительно на экране:
 * модель переживает уход в фон и открытие вложений, а непрочитанное в свёрнутом чате должно
 * дождаться возврата — иначе push уже показан, а бейдж тихо погас.
 */
internal fun shouldMarkLiveMessageRead(sessionId: String, openedSessionId: String?): Boolean =
    openedSessionId == sessionId
