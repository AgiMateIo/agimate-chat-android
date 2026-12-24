package ru.agimate.mobile.feature.chat

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test
import ru.agimate.mobile.data.views.ToolCallDescriptor
import ru.agimate.mobile.data.webchat.ChatMessage
import ru.agimate.mobile.data.webchat.MessageDirection
import ru.agimate.mobile.data.webchat.MessageStream
import kotlin.time.Instant

/**
 * Карточки собираются из строки прогресса и карты сигналов. Здесь проверяется только чистая часть:
 * порядок, приоритет сигнала, скрытие снятых карточек и кламп высоты.
 */
class InlineViewsTest {

    private fun line(
        id: String,
        ids: List<String>,
        calls: List<ToolCallDescriptor>? = null,
    ) = ChatMessage(
        rowId = id,
        messageId = id,
        direction = MessageDirection.AGENT,
        stream = MessageStream.PROGRESS,
        text = id,
        attachments = emptyList(),
        createdAt = Instant.fromEpochSeconds(0),
        toolCallIds = ids,
        toolCalls = calls,
    )

    private fun progress(message: ChatMessage) = ChatItem.Progress(message)

    private fun descriptor(id: String, view: String? = "ui://v") = ToolCallDescriptor(
        toolCallId = id,
        name = "show_$id",
        connectionId = "k1",
        viewUri = view,
    )

    @Test
    fun `cards follow id order without duplicates within a line`() {
        val cardLine = line(
            "l1",
            listOf("c1", "c2", "c1"),
            listOf(descriptor("c1"), descriptor("c2")),
        )

        val cards = InlineViewsState().cardsFor(cardLine)

        assertEquals(listOf("c1", "c2"), cards.map { it.toolCallId })
    }

    @Test
    fun `a signal descriptor wins over the history one`() {
        val history = descriptor("c1", view = "ui://old")
        val signal = descriptor("c1", view = "ui://new")
        val state = InlineViewsState(overrides = mapOf("c1" to signal))

        val card = state.cardsFor(line("l1", listOf("c1"), listOf(history))).single()

        assertEquals("ui://new", card.descriptor.viewUri)
        assertEquals(signal, card.descriptor)
    }

    @Test
    fun `no view — no connection or a withdrawn card gives no card`() {
        val cardLine = line(
            "l1",
            listOf("no-view", "no-connection", "withdrawn"),
            listOf(
                descriptor("no-view", view = null),
                descriptor("no-connection").copy(connectionId = null),
                descriptor("withdrawn"),
            ),
        )

        assertTrue(
            InlineViewsState(withdrawn = setOf("withdrawn")).cardsFor(cardLine).isEmpty(),
        )
    }

    @Test
    fun `cards are emitted before the line in reverse order`() {
        val item = progress(
            line("l1", listOf("c1", "c2"), listOf(descriptor("c1"), descriptor("c2"))),
        )

        val rows = buildChatRows(listOf(item), InlineViewsState(), agentId = "a1")

        assertEquals(listOf("v:c2", "v:c1", "p:l1"), rows.map { it.key })
    }

    @Test
    fun `cards attach to their own progress line`() {
        val newer = progress(
            line("l2", listOf("c2"), listOf(descriptor("c2"))),
        )
        val older = progress(
            line("l1", listOf("c1"), listOf(descriptor("c1"))),
        )

        val rows = buildChatRows(listOf(newer, older), InlineViewsState(), agentId = "a1")

        assertEquals(listOf("v:c2", "p:l2", "v:c1", "p:l1"), rows.map { it.key })
    }

    @Test
    fun `an unknown agent renders no cards`() {
        val item = progress(line("l1", listOf("c1"), listOf(descriptor("c1"))))

        val rows = buildChatRows(listOf(item), InlineViewsState(), agentId = null)

        assertTrue(rows.none { it is ChatRow.Card })
    }

    @Test
    fun `the same call id in two lines gives one card row`() {
        val first = progress(line("l1", listOf("c1"), listOf(descriptor("c1"))))
        val second = progress(line("l2", listOf("c1"), listOf(descriptor("c1"))))

        val rows = buildChatRows(listOf(first, second), InlineViewsState(), agentId = "a1")

        // Повтор ключа в LazyColumn — падение процесса, а не порченый кадр.
        assertEquals(1, rows.count { it is ChatRow.Card })
        assertEquals(listOf("v:c1", "p:l1", "p:l2"), rows.map { it.key })
    }

    @Test
    fun `height clamps to 320 and to seventy percent of the screen`() {
        assertEquals(320, clampInlineViewHeight(100.0, screenHeightDp = 800))
        assertEquals(560, clampInlineViewHeight(2000.0, screenHeightDp = 800))
        assertEquals(720, clampInlineViewHeight(2000.0, screenHeightDp = 2000))
        // Ландшафт: 70% экрана меньше минимума — минимум побеждает, coerceIn не бросает.
        assertEquals(320, clampInlineViewHeight(2000.0, screenHeightDp = 300))
    }

    @Test
    fun `height is also capped by the list viewport`() {
        assertEquals(500, clampInlineViewHeight(2000.0, screenHeightDp = 760, maxAvailableHeightDp = 500))
        assertEquals(320, clampInlineViewHeight(100.0, screenHeightDp = 760, maxAvailableHeightDp = 500))
        // Доступное место меньше 320 dp: нижняя граница опускается до него, а не переворачивает диапазон.
        assertEquals(294, clampInlineViewHeight(2000.0, screenHeightDp = 600, maxAvailableHeightDp = 294))
        assertEquals(0, clampInlineViewHeight(2000.0, screenHeightDp = 600, maxAvailableHeightDp = 0))
    }

    @Test
    fun `oversized page fits the list viewport with and without the disconnect banner`() {
        // Доступная элементам высота ленты: окно минус шапка 64 dp, композер ~124 dp и
        // contentPadding 2*12 dp; баннер обрыва ~28 dp. Зазор элемента карточки — 2 dp,
        // заголовок — 64 dp.
        val cases = listOf(
            760 to 548, // окно по умолчанию, без баннера
            600 to 388, // минимальное окно, без баннера
            600 to 360, // минимальное окно с баннером обрыва связи
            760 to 520, // окно по умолчанию с баннером
        )
        for ((windowHeight, viewport) in cases) {
            val maxContent = inlineViewContentMaxHeightDp(
                viewportHeightDp = viewport,
                itemGapDp = 2,
                headerHeightDp = 64,
            )
            val content = clampInlineViewHeight(
                requested = 2000.0,
                screenHeightDp = windowHeight,
                maxAvailableHeightDp = maxContent,
            )
            assertTrue(
                2 + 64 + content <= viewport,
                "карточка ($windowHeight/$viewport) не должна быть выше вьюпорта: $content",
            )
        }
        // Вьюпорт ниже заголовка и зазора даёт нулевую высоту содержимого, а не отрицательную.
        assertEquals(0, inlineViewContentMaxHeightDp(viewportHeightDp = 60, itemGapDp = 2, headerHeightDp = 64))
    }
}
