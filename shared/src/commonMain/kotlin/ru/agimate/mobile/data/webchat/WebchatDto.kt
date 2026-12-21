package ru.agimate.mobile.data.webchat

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.agimate.mobile.core.network.InstantSerializer
import ru.agimate.mobile.data.views.ToolCallDescriptorDto
import kotlin.time.Instant

/** Поток ответа агента. У своих сообщений `stream` = null. */
enum class MessageStream {
    /** Промежуточные шаги работы: «читаю таблицу», «ищу письмо». Их бывает много подряд. */
    PROGRESS,

    /** Собственно ответ, markdown. */
    ANSWER,

    /** Ошибка вместо ответа. */
    ERROR,

    /** Своё сообщение либо неизвестный сервер-сайд поток. */
    NONE;

    /** Непрочитанным считается сообщение агента со `stream` = answer или error. */
    val countsAsUnread: Boolean get() = this == ANSWER || this == ERROR

    companion object {
        fun parse(raw: String?): MessageStream = when (raw?.lowercase()) {
            "progress" -> PROGRESS
            "answer" -> ANSWER
            "error" -> ERROR
            else -> NONE
        }
    }
}

enum class MessageDirection {
    USER, AGENT;

    companion object {
        fun parse(raw: String?): MessageDirection =
            if (raw.equals("USER", ignoreCase = true)) USER else AGENT
    }
}

@Serializable
data class WebchatLastMessageDto(
    /** Обрезан до 160 символов сервером; `null`, когда сообщение было только из вложений. */
    val text: String? = null,
    val direction: String? = null,
    val hasAttachments: Boolean = false,
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant? = null,
)

@Serializable
data class WebchatContactDto(
    val agentId: String,
    val name: String = "",
    val description: String? = null,
    val enabled: Boolean = true,
    /** Сумма по всем перепискам этого агента. */
    val unreadCount: Long = 0,
    val lastMessage: WebchatLastMessageDto? = null,
    /** Переписка, из которой взято превью; `null` у агента, которому ещё не писали. */
    val lastSessionId: String? = null,
    @Serializable(with = InstantSerializer::class)
    val lastActivityAt: Instant? = null,
    /** Ключ называется именно так — не `running`. */
    val isRunning: Boolean = false,
)

@Serializable
data class WebchatSessionDto(
    val id: String,
    val channelId: String? = null,
    val agentId: String? = null,
    /**
     * Чем идёт переписка: `webchat`, `telegram`, `acp`, … Приложение работает только с веб-чатом и
     * фильтрует листинг по нему; у сессии другого коннектора `unreadCount`, `lastMessage` и
     * `isRunning` приходят нулями — их непрочитанное ведёт сам мессенджер.
     */
    val connectorCode: String? = null,
    /** У сессии субагента — переписка, на которую он работает; у обычной `null`. */
    val parentSessionId: String? = null,
    /** Генерируется из первого сообщения, режется до 80 символов; переименование его перекрывает. */
    val title: String? = null,
    @Serializable(with = InstantSerializer::class)
    val lastActivityAt: Instant? = null,
    /** Закрытые переписки приходят вместе с открытыми — фильтра нет, различать по этому полю. */
    @Serializable(with = InstantSerializer::class)
    val closedAt: Instant? = null,
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant? = null,
    val unreadCount: Long = 0,
    val lastMessage: WebchatLastMessageDto? = null,
    val isRunning: Boolean = false,
)

@Serializable
data class WebchatAttachmentDto(
    val type: String? = null,
    val fileId: String? = null,
    val mime: String? = null,
    val size: Long? = null,
    val name: String? = null,
    /**
     * Версия файла, которую несёт сообщение. Агент может переписать файл, оставив тот же `agf_`, —
     * тогда два сообщения с одним [fileId] показывают разное, и каждое обязано показывать своё.
     * Старым сообщениям сервер отдаёт `1`.
     */
    val version: Int = 1,
    /**
     * Подписанный адрес содержимого, живёт 15 минут. Приходит либо относительным (тогда **без**
     * префикса `/control`), либо абсолютным — прямой ссылкой в хранилище; вперемешку в одном
     * ответе. Разбирается в [ru.agimate.mobile.core.network.OriginProvider.fileUrl].
     */
    val url: String? = null,
)

@Serializable
data class WebchatMessageDto(
    /** Идентификатор строки: по нему считается порядок и им отмечают прочтение. */
    val id: String,
    /** Ключ доставки: по нему дедуплицируются real-time события. Порядка не несёт. */
    val messageId: String? = null,
    val direction: String? = null,
    val stream: String? = null,
    val text: String? = null,
    val parts: List<WebchatAttachmentDto>? = null,
    /**
     * Идентификаторы вызовов строки `TOOL_CALL`; у остальных строк отсутствуют. По ним строка
     * находит карточки вью, а не по тексту «🔧 …».
     */
    val toolCallIds: List<String>? = null,
    /**
     * Резолвнутые дескрипторы вызовов этой строки. `null` — не резолвили (старый бэкенд, сбой,
     * не TOOL_CALL); `[]` — резолвили, ни одного id строки нет в журнале. Массив может быть короче
     * `toolCallIds`: склейка только по `toolCallId`.
     */
    val toolCalls: List<ToolCallDescriptorDto>? = null,
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant? = null,
    /** Машинный дескриптор ошибки; осмыслен только у `stream == error`. */
    val error: MessageErrorDto? = null,
)

/**
 * Структурный дескриптор ошибки сообщения: код для локализации и строковые параметры.
 *
 * Пустой default нужен, чтобы `error: {}` или `code: null` не роняли разбор страницы истории или
 * всего live-события; пустой код отфильтрует маппер [ChatMessage.from].
 */
@Serializable(with = MessageErrorDtoSerializer::class)
data class MessageErrorDto(
    val code: String = "",
    val params: Map<String, String> = emptyMap(),
)

/**
 * Терпимый разбор дескриптора ошибки: бэкенд может прислать что угодно в `error` или `params`.
 * Не-объект в `error` даёт пустой DTO; `code` берётся только из JSON-строки; в `params` остаются
 * только строковые значения — null, числа, булевы, объекты и массивы игнорируются. Одна битая
 * обёртка не должна ронять разбор всей страницы или события.
 */
object MessageErrorDtoSerializer : KSerializer<MessageErrorDto> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("ru.agimate.MessageErrorDto") {
            element<String>("code", isOptional = true)
            element<Map<String, String>>("params", isOptional = true)
        }

    override fun deserialize(decoder: Decoder): MessageErrorDto {
        val element = (decoder as JsonDecoder).decodeJsonElement()
        val obj = element as? JsonObject ?: return MessageErrorDto()
        val code = (obj["code"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        val params = (obj["params"] as? JsonObject)
            ?.mapNotNull { (key, value) ->
                val primitive = value as? JsonPrimitive ?: return@mapNotNull null
                if (!primitive.isString) return@mapNotNull null
                key to primitive.content
            }
            ?.toMap()
            .orEmpty()
        return MessageErrorDto(code = code, params = params)
    }

    override fun serialize(encoder: Encoder, value: MessageErrorDto) {
        (encoder as JsonEncoder).encodeJsonElement(
            buildJsonObject {
                put("code", value.code)
                put(
                    "params",
                    buildJsonObject { value.params.forEach { (key, v) -> put(key, v) } },
                )
            },
        )
    }
}

@Serializable
data class StartSessionRequest(val agentId: String)

/** Заголовок длиннее 80 символов сервер отклоняет (`400`), а не режет молча. */
@Serializable
data class RenameSessionRequest(val title: String)

@Serializable
data class SendMessageRequest(
    val text: String? = null,
    val parts: List<AttachmentRef>? = null,
)

@Serializable
data class AttachmentRef(val fileId: String)

@Serializable
data class SendMessageResponseDto(
    val sessionId: String,
    val messageId: String,
)

/** Тело необязательно: без него сессия помечается прочитанной до конца. */
@Serializable
data class MarkReadRequest(val lastReadMessageId: String? = null)

@Serializable
data class CentrifugoTokenDto(
    val connectionToken: String,
    val subscriptionToken: String,
    val channel: String,
    /** Брать из ответа, не зашивать. */
    val wsUrl: String,
)

@Serializable
data class CancelSessionDto(
    val sessionId: String? = null,
    /** Сколько запусков попало под отмену. */
    val cancelled: Int = 0,
)
