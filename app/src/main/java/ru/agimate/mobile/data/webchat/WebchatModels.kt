package ru.agimate.mobile.data.webchat

import ru.agimate.mobile.R
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.core.ui.text.uiText
import ru.agimate.mobile.data.views.ToolCallDescriptor
import java.time.Instant
import java.util.UUID

/** Превью последнего сообщения для строки списка. */
data class MessagePreview(
    val text: String?,
    val fromAgent: Boolean,
    val hasAttachments: Boolean,
    val createdAt: Instant?,
) {
    /**
     * Что показать в строке. Пустой текст при вложении — не пустая строка: сообщение было только
     * из файлов.
     */
    val displayText: UiText
        get() = when {
            !text.isNullOrBlank() -> uiText(text)
            hasAttachments -> uiText(R.string.chat_attachment_generic)
            else -> uiText("")
        }

    companion object {
        fun from(dto: WebchatLastMessageDto?): MessagePreview? = dto?.let {
            MessagePreview(
                text = it.text,
                fromAgent = MessageDirection.parse(it.direction) == MessageDirection.AGENT,
                hasAttachments = it.hasAttachments,
                createdAt = it.createdAt,
            )
        }
    }
}

/** Агент как контакт: сам агент плюс состояние переписки с ним. */
data class Contact(
    val agentId: String,
    val name: String,
    val description: String?,
    /** Выключенный агент: историю показываем, отправку запрещаем. */
    val enabled: Boolean,
    val unreadCount: Long,
    val preview: MessagePreview?,
    /** Переписка, из которой взято превью, — её и открывать по тапу. */
    val lastSessionId: String?,
    val lastActivityAt: Instant?,
    val isRunning: Boolean,
) {
    companion object {
        fun from(dto: WebchatContactDto) = Contact(
            agentId = dto.agentId,
            name = dto.name,
            description = dto.description,
            enabled = dto.enabled,
            unreadCount = dto.unreadCount,
            preview = MessagePreview.from(dto.lastMessage),
            lastSessionId = dto.lastSessionId,
            lastActivityAt = dto.lastActivityAt,
            isRunning = dto.isRunning,
        )
    }
}

data class ChatSession(
    /** В ответе это `id`: сессия — самостоятельный ресурс, а не деталь веб-чата. */
    val sessionId: String,
    val agentId: String?,
    /** Чем идёт переписка; приложение показывает только [WebchatRepository.CONNECTOR_WEBCHAT]. */
    val connectorCode: String?,
    /** У сессии субагента — переписка, на которую он работает. Такие приложение не показывает. */
    val parentSessionId: String?,
    val title: String?,
    /** Свежесть переписки целиком, а не только последнего сообщения. */
    val lastActivityAt: Instant?,
    val closedAt: Instant?,
    val createdAt: Instant?,
    val unreadCount: Long,
    val preview: MessagePreview?,
    val isRunning: Boolean,
) {
    val isClosed: Boolean get() = closedAt != null

    companion object {
        fun from(dto: WebchatSessionDto) = ChatSession(
            sessionId = dto.id,
            agentId = dto.agentId,
            connectorCode = dto.connectorCode,
            parentSessionId = dto.parentSessionId,
            title = dto.title,
            lastActivityAt = dto.lastActivityAt,
            closedAt = dto.closedAt,
            createdAt = dto.createdAt,
            unreadCount = dto.unreadCount,
            preview = MessagePreview.from(dto.lastMessage),
            isRunning = dto.isRunning,
        )
    }
}

data class Attachment(
    val fileId: String?,
    val mime: String?,
    val size: Long?,
    val name: String?,
    /** Версия файла этого сообщения — см. [WebchatAttachmentDto.version]. */
    val version: Int = 1,
    /** Подписанный адрес как его отдал сервер: относительный или абсолютный. См. OriginProvider.fileUrl. */
    val url: String?,
) {
    val isImage: Boolean get() = mime?.startsWith("image/") == true

    companion object {
        fun from(dto: WebchatAttachmentDto) = Attachment(
            fileId = dto.fileId,
            mime = dto.mime,
            size = dto.size,
            name = dto.name,
            version = dto.version,
            url = dto.url,
        )
    }
}

/**
 * Структурный дескриптор ошибки сообщения: код для локализации и параметры подстановки.
 * Переносится в модель только у сообщений `stream == error` с непустым кодом.
 */
data class MessageError(
    val code: String,
    val params: Map<String, String> = emptyMap(),
)

/**
 * Правило границы модели для ошибки: она относится только к потоку `error` и требует непустого
 * кода. Всё остальное — неизвестный или пустой код, ошибка на другом стриме — `null`, и экран
 * покажет серверный `text`.
 */
internal fun messageErrorFrom(dto: MessageErrorDto?, stream: MessageStream): MessageError? {
    if (stream != MessageStream.ERROR) return null
    if (dto == null || dto.code.isBlank()) return null
    return MessageError(code = dto.code, params = dto.params)
}

/**
 * Сообщение переписки.
 *
 * @param rowId идентификатор строки — по нему считается порядок и им отмечают прочтение
 * @param messageId ключ доставки — по нему дедуплицируются real-time события, порядка не несёт
 */
data class ChatMessage(
    val rowId: String?,
    val messageId: String?,
    val direction: MessageDirection,
    val stream: MessageStream,
    val text: String?,
    val attachments: List<Attachment>,
    val createdAt: Instant?,
    /** Идентификаторы вызовов строки `TOOL_CALL`; у остальных строк — `null`. */
    val toolCallIds: List<String>? = null,
    /** Дескрипторы вызовов; `null` — не резолвили, `[]` — резолвили, вью нет. */
    val toolCalls: List<ToolCallDescriptor>? = null,
    /** Дескриптор ошибки; есть только у `stream == error` с непустым кодом. */
    val error: MessageError? = null,
    /** Оптимистично показанное своё сообщение, ещё не подтверждённое сервером. */
    val pending: Boolean = false,
    /** Отправка не удалась — показать повтор. */
    val failed: Boolean = false,
    /** Локальный ключ оптимистичного сообщения: по нему схлопываем эхо. */
    val localId: String? = null,
    /**
     * Ключ элемента списка: у подтверждённых — id строки, у оптимистичных — локальный, у живых —
     * `messageId`.
     *
     * Считается один раз при создании, а не свойством-геттером, и потому обязан быть непустым:
     * два одинаковых ключа роняют LazyColumn, а все три идентификатора объявлены необязательными.
     * Последняя ступень — сгенерированный id: сообщение без единого идентификатора всё равно
     * останется различимым.
     *
     * `copy` ключ не пересчитывает, и это то, что нужно: правки сообщения (пришёл `messageId`,
     * снялся `pending`) не должны выглядеть для списка как другой элемент. Единственное место, где
     * ключ передают явно, — схлопывание эха в [ru.agimate.mobile.feature.chat.mergeLiveMessage].
     */
    val key: String = rowId ?: localId ?: messageId ?: UUID.randomUUID().toString(),
) {
    val isOwn: Boolean get() = direction == MessageDirection.USER

    companion object {
        fun from(dto: WebchatMessageDto): ChatMessage {
            val stream = MessageStream.parse(dto.stream)
            return ChatMessage(
                rowId = dto.id,
                messageId = dto.messageId,
                direction = MessageDirection.parse(dto.direction),
                stream = stream,
                text = dto.text,
                attachments = dto.parts.orEmpty().map(Attachment::from),
                createdAt = dto.createdAt,
                toolCallIds = dto.toolCallIds,
                toolCalls = dto.toolCalls?.map(ToolCallDescriptor::from),
                error = messageErrorFrom(dto.error, stream),
            )
        }
    }
}
