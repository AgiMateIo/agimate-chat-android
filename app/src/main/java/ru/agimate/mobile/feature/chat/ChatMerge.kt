package ru.agimate.mobile.feature.chat

import ru.agimate.mobile.data.webchat.ChatMessage

/**
 * @param messages лента после вливания, от новых к старым
 * @param applied  `false`, если сообщение оказалось повтором и ленту менять не пришлось
 */
data class LiveMerge(val messages: List<ChatMessage>, val applied: Boolean)

/**
 * Вливает живое сообщение в ленту.
 *
 * Два правила, без которых лента поедет:
 *  - доставка at-least-once, поэтому дедупликация по `messageId`: одно и то же сообщение может
 *    прийти дважды, в том числе при восстановлении подписки после разрыва;
 *  - своё сообщение возвращается эхом с `direction: "USER"` — это синхронизация между устройствами.
 *    Оптимистично показанное надо схлопнуть с эхом, а не показать дважды.
 */
fun mergeLiveMessage(current: List<ChatMessage>, incoming: ChatMessage): LiveMerge {
    val incomingId = incoming.messageId

    if (incoming.isOwn) {
        // Сначала кандидат с известным messageId: ответ POST мог уже прийти, и тогда эхо относится
        // именно к нему, даже если рядом лежит более свежий пузырь с тем же текстом.
        val byId = if (incomingId != null) {
            current.indexOfLast { candidate ->
                candidate.isOwn && candidate.localId != null &&
                    candidate.messageId != null && candidate.messageId == incomingId
            }
        } else {
            -1
        }
        // Ответ на отправку ещё не пришёл, и messageId у нас нет. Совпадение по тексту —
        // единственное, чем можно отличить своё эхо от сообщения, отправленного в этот же момент с
        // другого устройства. Список хранится от новых к старым, поэтому indexOfLast — самый
        // старый кандидат (FIFO: два одинаковых сообщения подряд схлопываются по очереди).
        val index = if (byId >= 0) {
            byId
        } else {
            current.indexOfLast { candidate ->
                candidate.isOwn && candidate.localId != null &&
                    candidate.messageId == null && candidate.text == incoming.text
            }
        }
        if (index >= 0) {
            val merged = current.toMutableList()
            merged[index] = incoming.copy(
                localId = current[index].localId,
                // Ключ берём у сообщения, в которое схлопываем: для списка это тот же элемент, и
                // смена ключа показала бы переотрисовку на ровном месте.
                key = current[index].key,
            )
            return LiveMerge(merged, applied = true)
        }
    }

    if (incomingId != null && current.any { it.messageId == incomingId }) {
        return LiveMerge(current, applied = false)
    }

    return LiveMerge(listOf(incoming) + current, applied = true)
}

/**
 * Подкладывает первую страницу истории под то, что уже успело прийти живьём.
 *
 * Подписка на канал поднимается раньше, чем приезжает история, и сообщение, пришедшее в это окно,
 * присваиванием ленты стёрлось бы насовсем: доставка at-least-once, но не «навсегда» —
 * Centrifugo второй раз его не пришлёт, и в чате оно не появится до переоткрытия экрана.
 *
 * Пересечение убирается по `messageId`: то, что уже есть в истории, у неё и берём — там, в отличие
 * от живого события, есть `id` строки, которым отмечают прочтение.
 */
fun mergeHistoryPage(live: List<ChatMessage>, page: List<ChatMessage>): List<ChatMessage> {
    if (live.isEmpty()) return page

    val known = page.mapNotNullTo(mutableSetOf()) { it.messageId }
    return live.filter { it.messageId == null || it.messageId !in known } + page
}

/**
 * Свежая первая страница взамен ленты — после разрыва, пропущенное за который не восстановилось.
 *
 * Слить её со всей прежней лентой нельзя: за разрыв могло прийти больше страницы, и между ней и
 * прежней историей осталась бы дыра, которую не видно. Поэтому лента начинается заново, а с прежней
 * переносится то, чего в странице быть не может:
 *  - своё неотправленное — его на сервере нет;
 *  - живое, пришедшее, пока страница ехала, — подписка к этому моменту уже работает, и второй раз
 *    такое сообщение никто не пришлёт. Живое старше начала страницы — это прежняя история, а не
 *    новинка, его не переносим.
 */
fun resyncNewestPage(current: List<ChatMessage>, page: List<ChatMessage>): List<ChatMessage> {
    val known = page.mapNotNullTo(mutableSetOf()) { it.messageId }
    val head = page.firstOrNull()?.createdAt
    val kept = current.filter { message ->
        message.pending || (
            message.rowId == null &&
                message.messageId != null && message.messageId !in known &&
                (head == null || message.createdAt == null || message.createdAt >= head)
            )
    }
    return mergeHistoryPage(kept, page)
}

/**
 * Дописывает страницу постарше в хвост ленты.
 *
 * Выборка идёт по смещению, а лента растёт с того же конца, от которого считается смещение: пришло
 * одно новое сообщение — и всё окно уехало на позицию. То, что было последним на прошлой странице,
 * приезжает первым на следующей. Раньше страницы склеивались сложением, и такой повтор давал в
 * списке два элемента с одним ключом, а это не порченый кадр, а падение процесса: Compose проверяет
 * ключи и бросает исключение в главном потоке. Ловилось это одним движением пальца вверх в переписке
 * длиннее пятидесяти сообщений — то есть в любой живой.
 *
 * Сравниваем по всем трём приметам сразу. `key` ловит сдвиг окна (у истории он из `rowId`),
 * `messageId` — пересечение с тем, что уже пришло живьём, где ключ построен иначе. Потери сообщения
 * здесь не бывает: сдвиг добавляет повтор в начало страницы, а не выбрасывает строку из середины.
 */
fun appendOlderPage(current: List<ChatMessage>, page: List<ChatMessage>): List<ChatMessage> {
    if (current.isEmpty()) return page

    val keys = current.mapTo(mutableSetOf()) { it.key }
    val ids = current.mapNotNullTo(mutableSetOf()) { it.messageId }
    val rows = current.mapNotNullTo(mutableSetOf()) { it.rowId }

    return current + page.filterNot { candidate ->
        candidate.key in keys ||
            candidate.messageId?.let { it in ids } == true ||
            candidate.rowId?.let { it in rows } == true
    }
}
