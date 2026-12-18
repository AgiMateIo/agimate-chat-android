package ru.agimate.mobile.feature.sessions

import ru.agimate.mobile.data.webchat.ChatSession

/**
 * Что строка переписки показывает второй строкой, если не работает агент и нет черновика.
 *
 * Чистая модель, а не готовый текст: «Вы: …» и «Вложение» — переводы, а язык строки известен
 * только композиции. Заодно правило «пустой текст при вложении — не пустая строка» проверяется
 * без Android.
 */
sealed interface SessionRowPreview {
    data class Message(val text: String, val fromAgent: Boolean) : SessionRowPreview
    data object Attached : SessionRowPreview
    data object Empty : SessionRowPreview
}

fun sessionRowPreview(session: ChatSession): SessionRowPreview {
    val preview = session.preview ?: return SessionRowPreview.Empty
    val text = preview.text
    return when {
        !text.isNullOrBlank() -> SessionRowPreview.Message(text, preview.fromAgent)
        preview.hasAttachments -> SessionRowPreview.Attached
        else -> SessionRowPreview.Empty
    }
}
