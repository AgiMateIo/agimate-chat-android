package ru.agimate.mobile.feature.chat

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ru.agimate.mobile.core.ui.format.TimeFormat
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.MessageStream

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
    timeFormat: TimeFormat,
    zone: TimeZone = TimeZone.currentSystemDefault(),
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
                older.toLocalDateTime(zone).date != newest.toLocalDateTime(zone).date
            if (startsNewDay) {
                items += ChatItem.DaySeparator(
                    // Ключ — по сообщению, над которым разделитель встал, а не по дате. Сообщение
                    // без `createdAt` разрывает ленту на «разные дни» посередине, и одна и та же
                    // дата даёт два разделителя, а на повторившемся ключе LazyColumn падает.
                    key = "d:${message.key}",
                    label = timeFormat.daySeparator(newest, zone),
                )
            }
        }
    }

    return items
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
