package ru.agimate.mobile.data.views

/**
 * Вызов тула в строке переписки. [viewUri] — подсказка для карточки: `null` значит «вью нет»,
 * а не «ещё не знаем». [connectionId] может отсутствовать у вызова без коннекции.
 */
data class ToolCallDescriptor(
    val toolCallId: String,
    val name: String,
    val connectionId: String?,
    val viewUri: String?,
) {
    companion object {
        fun from(dto: ToolCallDescriptorDto) = ToolCallDescriptor(
            toolCallId = dto.toolCallId,
            name = dto.name,
            connectionId = dto.connectionId,
            viewUri = dto.viewUri,
        )
    }
}
