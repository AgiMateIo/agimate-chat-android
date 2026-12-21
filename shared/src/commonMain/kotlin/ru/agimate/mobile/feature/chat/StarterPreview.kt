package ru.agimate.mobile.feature.chat

import ru.agimate.mobile.data.agents.Starter

private const val STARTERS_PREVIEW = 6

/** Что показать из списка подсказок: первые [shown] и сколько осталось за «Ещё N…». */
data class StarterPreview(val shown: List<Starter>, val rest: Int)

fun starterPreview(
    items: List<Starter>,
    expanded: Boolean,
    preview: Int = STARTERS_PREVIEW,
): StarterPreview {
    if (expanded) return StarterPreview(shown = items, rest = 0)
    val shown = items.take(preview.coerceAtLeast(0))
    return StarterPreview(shown = shown, rest = items.size - shown.size)
}
