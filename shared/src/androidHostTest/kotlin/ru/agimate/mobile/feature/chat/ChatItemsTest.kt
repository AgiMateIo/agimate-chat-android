package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.datetime.TimeZone
import ru.agimate.mobile.core.ui.format.TimeFormat
import ru.agimate.mobile.data.views.ToolCallDescriptor
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.MessageDirection
import ru.agimate.mobile.data.webchat.MessageStream
import ru.agimate.mobile.testing.FakePlatformFormatters
import kotlin.time.Instant

class ChatItemsTest {

    private val zone = TimeZone.UTC
    private val timeFormat = TimeFormat(FakePlatformFormatters())

    private fun message(
        id: String,
        stream: MessageStream,
        at: String,
        text: String = id,
        toolCallIds: List<String>? = null,
    ) = ChatMessage(
        rowId = id,
        messageId = id,
        direction = if (stream == MessageStream.NONE) MessageDirection.USER else MessageDirection.AGENT,
        stream = stream,
        text = text,
        attachments = emptyList(),
        createdAt = Instant.parse(at),
        toolCallIds = toolCallIds,
    )

    private fun descriptor(id: String) = ToolCallDescriptor(
        toolCallId = id,
        name = "show_$id",
        connectionId = "k1",
        viewUri = "ui://v",
    )

    @Test
    fun `consecutive progress lines stay separate items in feed order`() {
        // Лента приходит от новых к старым.
        val feed = listOf(
            message("answer", MessageStream.ANSWER, "2026-08-15T10:00:10Z"),
            message("p3", MessageStream.PROGRESS, "2026-08-15T10:00:07Z"),
            message("p2", MessageStream.PROGRESS, "2026-08-15T10:00:05Z"),
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z"),
            message("ask", MessageStream.NONE, "2026-08-15T10:00:00Z"),
        )

        val items = buildChatItems(feed, timeFormat, zone)

        val progress = items.filterIsInstance<ChatItem.Progress>()
        assertEquals("каждая строка прогресса — свой элемент", listOf("p3", "p2", "p1"), progress.map { it.message.messageId })
        assertEquals(listOf("p:p3", "p:p2", "p:p1"), progress.map { it.key })

        val bubbles = items.filterIsInstance<ChatItem.Bubble>()
        assertEquals(listOf("answer", "ask"), bubbles.map { it.message.messageId })
        assertEquals(
            listOf("m:answer", "p:p3", "p:p2", "p:p1", "m:ask", "d:ask"),
            items.map { it.key },
        )
    }

    @Test
    fun `progress runs separated by an answer stay separate items`() {
        val feed = listOf(
            message("a2", MessageStream.ANSWER, "2026-08-15T10:10:00Z"),
            message("p2", MessageStream.PROGRESS, "2026-08-15T10:09:00Z"),
            message("a1", MessageStream.ANSWER, "2026-08-15T10:05:00Z"),
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:04:00Z"),
        )

        val items = buildChatItems(feed, timeFormat, zone)

        assertEquals(
            listOf("p2", "p1"),
            items.filterIsInstance<ChatItem.Progress>().map { it.message.messageId },
        )
    }

    @Test
    fun `progress keys are unique and stable across rebuilds`() {
        val feed = listOf(
            message("answer", MessageStream.ANSWER, "2026-08-15T10:00:10Z"),
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z"),
            message("p0", MessageStream.PROGRESS, "2026-08-15T10:00:02Z"),
        )

        val first = buildChatItems(feed, timeFormat, zone).map { it.key }
        val second = buildChatItems(feed, timeFormat, zone).map { it.key }

        assertEquals(first, second)
        assertEquals(first.size, first.distinct().size)
    }

    @Test
    fun `a day separator sits above the first message of that day`() {
        val feed = listOf(
            message("today", MessageStream.ANSWER, "2026-08-15T09:00:00Z"),
            message("yesterday-2", MessageStream.ANSWER, "2026-08-14T18:00:00Z"),
            message("yesterday-1", MessageStream.NONE, "2026-08-14T17:00:00Z"),
        )

        val items = buildChatItems(feed, timeFormat, zone)
        val keys = items.map { it.key }

        // Список рисуется перевёрнутым, поэтому «после» в массиве означает «выше» на экране.
        // Ключ разделителя — по сообщению, над которым он встал.
        assertEquals(
            listOf("m:today", "d:today", "m:yesterday-2", "m:yesterday-1", "d:yesterday-1"),
            keys,
        )
    }

    @Test
    fun `day separators around progress lines keep the feed order`() {
        val feed = listOf(
            message("p2", MessageStream.PROGRESS, "2026-08-15T10:00:05Z"),
            message("p1", MessageStream.PROGRESS, "2026-08-14T23:59:00Z"),
        )

        val keys = buildChatItems(feed, timeFormat, zone).map { it.key }

        assertEquals(listOf("p:p2", "d:p2", "p:p1", "d:p1"), keys)
    }

    /** Сообщение без времени разрывает ленту посередине — два разделителя одной даты. */
    @Test
    fun `a message without a timestamp does not produce a duplicate key`() {
        val feed = listOf(
            message("a", MessageStream.ANSWER, "2026-08-15T10:00:00Z"),
            message("b", MessageStream.ANSWER, "2026-08-15T09:00:00Z").copy(createdAt = null),
            message("c", MessageStream.ANSWER, "2026-08-15T08:00:00Z"),
        )

        val keys = buildChatItems(feed, timeFormat, zone).map { it.key }

        assertEquals("на повторившемся ключе LazyColumn падает", keys.size, keys.distinct().size)
    }

    @Test
    fun `empty feed produces no items`() {
        assertTrue(buildChatItems(emptyList(), timeFormat, zone).isEmpty())
    }

    /**
     * Последняя линия обороны: дубликаты убираются при склейке страниц, но лента собирается из
     * трёх источников сразу, и повторившийся ключ здесь означает не порченый кадр, а падение.
     */
    @Test
    fun `a repeated message key never reaches the list twice`() {
        val duplicate = message("m-7", MessageStream.ANSWER, "2026-08-15T10:00:00Z")
        val feed = listOf(
            duplicate,
            duplicate,
            message("m-6", MessageStream.ANSWER, "2026-08-15T09:59:00Z"),
        )

        val items = buildChatItems(feed, timeFormat, zone)
        val keys = items.map { it.key }

        assertEquals(keys.size, keys.distinct().size)
        assertEquals(
            listOf("m-7", "m-6"),
            items.filterIsInstance<ChatItem.Bubble>().map { it.message.messageId },
        )
    }

    @Test
    fun `a repeated progress line never reaches the list twice`() {
        val step = message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z")
        val feed = listOf(
            message("answer", MessageStream.ANSWER, "2026-08-15T10:00:10Z"),
            step,
            step,
            message("ask", MessageStream.NONE, "2026-08-15T10:00:00Z"),
        )

        val items = buildChatItems(feed, timeFormat, zone)

        assertEquals(
            listOf("p1"),
            items.filterIsInstance<ChatItem.Progress>().map { it.message.messageId },
        )
        val keys = items.map { it.key }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun `an older progress line without cards makes the pair tight even when newer has cards`() {
        val newer = ChatItem.Progress(
            message("p2", MessageStream.PROGRESS, "2026-08-15T10:00:05Z", toolCallIds = listOf("c1")),
        )
        val older = ChatItem.Progress(
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z"),
        )
        val olderEmpty = ChatItem.Progress(
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z", toolCallIds = emptyList()),
        )

        assertTrue(tightProgressGap(newer, older))
        assertTrue(tightProgressGap(newer, olderEmpty))
    }

    @Test
    fun `an older progress line with cards keeps the normal gap`() {
        val newer = ChatItem.Progress(
            message("p2", MessageStream.PROGRESS, "2026-08-15T10:00:05Z"),
        )
        val older = ChatItem.Progress(
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z", toolCallIds = listOf("c1")),
        )

        assertFalse(tightProgressGap(newer, older))
    }

    @Test
    fun `row spacing is tight between progress lines only when the older one has no cards`() {
        val feed = listOf(
            message("p3", MessageStream.PROGRESS, "2026-08-15T10:00:07Z", toolCallIds = listOf("c3")),
            message("p2", MessageStream.PROGRESS, "2026-08-15T10:00:05Z"),
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z"),
        )

        val rows = buildChatRows(buildChatItems(feed, timeFormat, zone), InlineViewsState(), agentId = null)

        assertEquals(
            listOf(true, true, false, false),
            rows.map { (it as ChatRow.Message).tightBefore },
        )
        assertEquals(2, rowTopGapDp(rows[0], isOldest = false))
        assertEquals(2, rowTopGapDp(rows[1], isOldest = false))
        assertEquals(12, rowTopGapDp(rows[2], isOldest = false))
        assertEquals(0, rowTopGapDp(rows[3], isOldest = true))
    }

    @Test
    fun `older progress line with cards keeps the twelve dp gap in rows`() {
        val feed = listOf(
            message("p2", MessageStream.PROGRESS, "2026-08-15T10:00:05Z"),
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z", toolCallIds = listOf("c1")),
        )

        val rows = buildChatRows(buildChatItems(feed, timeFormat, zone), InlineViewsState(), agentId = null)

        assertEquals(listOf(false, false, false), rows.map { (it as ChatRow.Message).tightBefore })
        assertEquals(12, rowTopGapDp(rows[0], isOldest = false))
    }

    @Test
    fun `non-progress neighbours keep the normal gap`() {
        val feed = listOf(
            message("a2", MessageStream.ANSWER, "2026-08-15T10:00:10Z"),
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:05Z"),
            message("a1", MessageStream.ANSWER, "2026-08-15T10:00:00Z"),
        )

        val rows = buildChatRows(buildChatItems(feed, timeFormat, zone), InlineViewsState(), agentId = null)

        assertTrue(rows.all { (it as ChatRow.Message).tightBefore.not() })
        assertEquals(12, rowTopGapDp(rows[0], isOldest = false))
        assertEquals(12, rowTopGapDp(rows[1], isOldest = false))
    }

    @Test
    fun `cards glue to their progress line with tight spacing and block gap stays on the message`() {
        val feed = listOf(
            message(
                "p2",
                MessageStream.PROGRESS,
                "2026-08-15T10:00:05Z",
                toolCallIds = listOf("c1"),
            ).copy(toolCalls = listOf(descriptor("c1"))),
            message("p1", MessageStream.PROGRESS, "2026-08-15T10:00:03Z"),
        )

        val rows = buildChatRows(buildChatItems(feed, timeFormat, zone), InlineViewsState(), agentId = "a1")

        assertEquals(listOf("v:c1", "p:p2", "p:p1", "d:p1"), rows.map { it.key })
        assertEquals(2, rowTopGapDp(rows[0], isOldest = false))
        assertEquals("зазор между блоками — над строкой прогресса", 2, rowTopGapDp(rows[1], isOldest = false))
        assertEquals(12, rowTopGapDp(rows[2], isOldest = false))
        assertEquals(0, rowTopGapDp(rows[3], isOldest = true))
    }
}
