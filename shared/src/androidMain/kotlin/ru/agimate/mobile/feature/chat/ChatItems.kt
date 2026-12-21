package ru.agimate.mobile.feature.chat

import ru.agimate.mobile.core.ui.format.TimeFormat
import ru.agimate.mobile.core.ui.text.UiText
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.MessageStream
import java.time.ZoneId
import kotlin.time.toJavaInstant

/** Элемент ленты. Лента хранится «от новых к старым» — так же, как её отдаёт сервер. */
sealed interface ChatItem {
    val key: String

    data class Bubble(val message: ChatMessage) : ChatItem {
        override val key: String get() = "m:${message.key}"
    }

    /**
     * Один промежуточный шаг агента. Каждый шаг — отдельная строка: свёрнутая группа прятала,
     * чем именно агент занят, а компактная строка с шестерёнкой читается как лог и при этом не
     * превращает ленту в пузыри.
     */
    data class Progress(val message: ChatMessage) : ChatItem {
        override val key: String get() = "p:${message.key}"
    }

    data class DaySeparator(override val key: String, val label: UiText) : ChatItem
}

/** Обычный вертикальный зазор между строками ленты. */
internal const val CHAT_GAP_DP = 12

/** Зазор внутри плотного блока: карточки-строки прогресса и пара progress-строк без карточек. */
internal const val CHAT_TIGHT_GAP_DP = 2

/**
 * Собирает ленту: пузыри, строки прогресса и разделители дней.
 *
 * Вход — сообщения от новых к старым (как приходят с сервера и как рисует LazyColumn с
 * `reverseLayout`). Разделитель дня встаёт после последнего сообщения этого дня в массиве, потому
 * что при перевёрнутой отрисовке «после» означает «выше».
 *
 * Повторившийся ключ здесь отбрасывается, и это не забота о красоте списка: LazyColumn на двух
 * одинаковых ключах бросает исключение в главном потоке, то есть роняет приложение. Дубликаты
 * убираются в источнике — при склейке страниц и живых событий, — но лента собирается из трёх
 * потоков сразу, и цена пропущенного случая слишком велика, чтобы полагаться на одну проверку.
 * Отбрасываем именно повтор: он всегда второе появление того же сообщения, и показывать его дважды
 * всё равно было бы неправильно.
 */
fun buildChatItems(
    source: List<ChatMessage>,
    zone: ZoneId = ZoneId.systemDefault(),
): List<ChatItem> {
    val messages = source.distinctByKey()
    val items = mutableListOf<ChatItem>()

    for ((index, message) in messages.withIndex()) {
        items += if (message.stream == MessageStream.PROGRESS) {
            ChatItem.Progress(message)
        } else {
            ChatItem.Bubble(message)
        }

        val newest = message.createdAt
        if (newest != null) {
            val older = messages.getOrNull(index + 1)?.createdAt
            val startsNewDay = older == null ||
                older.toJavaInstant().atZone(zone).toLocalDate() != newest.toJavaInstant().atZone(zone).toLocalDate()
            if (startsNewDay) {
                items += ChatItem.DaySeparator(
                    // Ключ — по сообщению, над которым разделитель встал, а не по дате. Сообщение
                    // без `createdAt` разрывает ленту на «разные дни» посередине, и одна и та же
                    // дата даёт два разделителя, а на повторившемся ключе LazyColumn падает.
                    key = "d:${message.key}",
                    label = TimeFormat.daySeparator(newest, zone),
                )
            }
        }
    }

    return items
}

/**
 * Пара соседних progress-строк читается плотнее, когда у более старой из них нет карточек: тогда
 * это просто строки лога подряд. Если у старой строки есть вью, её карточка вклинивается между
 * строками, и зазор над новой строкой должен быть обычным — иначе карточка прилипает к чужой
 * строке. У новой строки карточки могут быть — они висят под ней и на зазор над ней не влияют.
 */
internal fun tightProgressGap(
    newer: ChatItem.Progress,
    older: ChatItem.Progress,
): Boolean = older.message.toolCallIds.isNullOrEmpty()

/**
 * Строка ленты после разворачивания строк прогресса в карточки.
 *
 * `ChatItem` остаётся про сообщения; карточка — не сообщение, а поверхность, привязанная к строке
 * вызова. Держать её отдельным типом дешевле, чем учить `buildChatItems` знать про дескрипторы.
 */
sealed interface ChatRow {
    val key: String

    /**
     * @param tightBefore зазор над строкой (к предыдущему блоку в хронологическом порядке) равен
     * 2 dp вместо обычных 12 dp.
     */
    data class Message(val item: ChatItem, val tightBefore: Boolean = false) : ChatRow {
        override val key: String get() = item.key
    }

    data class Card(val ref: InlineCardRef) : ChatRow {
        override val key: String get() = "v:${ref.toolCallId}"
    }
}

/**
 * Зазор над строкой в dp.
 *
 * Список перевёрнут, поэтому «над строкой» — это зазор к более старому соседу (следующему в
 * списке). У самой старой строки зазора сверху нет. Карточки внутри блока прогресса и граница
 * «карточка — её строка» всегда плотные: 2 dp. Обычный или плотный зазор между блоками живёт
 * только на строке сообщения.
 */
internal fun rowTopGapDp(row: ChatRow, isOldest: Boolean): Int = when {
    isOldest -> 0
    row is ChatRow.Card -> CHAT_TIGHT_GAP_DP
    row is ChatRow.Message && row.tightBefore -> CHAT_TIGHT_GAP_DP
    else -> CHAT_GAP_DP
}

/**
 * Разворачивает ленту в строки для `LazyColumn`.
 *
 * Список перевёрнут: меньший индекс — ниже на экране. Карточка «под строкой прогресса» обязана
 * стоять **перед** ней в списке, а внутри блока — в обратном порядке, чтобы сверху вниз они
 * читались как `toolCallIds` строки. Без агента карточек нет: страницу нечем адресовать.
 */
fun buildChatRows(
    items: List<ChatItem>,
    inline: InlineViewsState,
    agentId: String?,
): List<ChatRow> {
    fun tightBeforeAt(index: Int): Boolean {
        val item = items[index] as? ChatItem.Progress ?: return false
        val older = items.getOrNull(index + 1) as? ChatItem.Progress ?: return false
        return tightProgressGap(item, older)
    }

    if (agentId == null) {
        return items.mapIndexed { index, item ->
            ChatRow.Message(item, tightBefore = tightBeforeAt(index))
        }
    }

    // Ключ карточки — `toolCallId`, общий на всю ленту: повтор в двух строках уронил бы
    // LazyColumn, поэтому карточка показывается один раз.
    val seenCards = HashSet<String>()
    return items.flatMapIndexed { index, item ->
        if (item is ChatItem.Progress) {
            val cards = inline.cardsFor(item.message).asReversed().mapNotNull { ref ->
                if (seenCards.add(ref.toolCallId)) ChatRow.Card(ref) else null
            }
            cards + ChatRow.Message(item, tightBefore = tightBeforeAt(index))
        } else {
            listOf(ChatRow.Message(item, tightBefore = false))
        }
    }
}

/**
 * Первое вхождение каждого ключа. Дешёвый путь — когда дублей нет — не создаёт нового списка.
 */
private fun List<ChatMessage>.distinctByKey(): List<ChatMessage> {
    val seen = HashSet<String>(size)
    var duplicates = false
    for (message in this) {
        if (!seen.add(message.key)) {
            duplicates = true
            break
        }
    }
    if (!duplicates) return this

    val unique = HashSet<String>(size)
    return filter { unique.add(it.key) }
}
