package ru.agimate.mobile.data.drafts

import ru.agimate.mobile.data.files.PendingAttachment

/**
 * Чистые правки карты черновиков: восстановление снимка после неудачной отправки, переезд под ключ
 * созданной сессии и точечная правка вложения. Вынесены из [DraftStore], чтобы их правила
 * проверялись без Keystore и корутин.
 */

/**
 * Восстановить черновик из снимка. Уже загруженные вложения (с `fileId`) считаются завершёнными,
 * а недогруженные остаются в том же состоянии — загрузку заново не запускаем.
 *
 * Пустой черновик не хранится: неудачная отправка пустого сообщения не должна оставлять запись.
 * `agentId` из аргумента не затирает уже известный, если его не передали.
 */
internal fun Map<String, Draft>.withRestored(
    key: String,
    agentId: String?,
    text: String,
    attachments: List<PendingAttachment>,
    updatedAt: Long,
): Map<String, Draft> {
    val existing = this[key]
    val restored = Draft(
        sessionId = key,
        agentId = agentId ?: existing?.agentId,
        text = text,
        attachments = attachments.map { if (it.fileId != null) it.copy(uploading = false) else it },
        updatedAt = updatedAt,
    )
    return if (restored.isEmpty) this - key else this + (key to restored)
}

/**
 * Перенести черновик с одного ключа на другой (черновик агента → созданная сессия).
 *
 * Если под новым ключом уже что-то есть, тексты и вложения сливаются: непустой переносимый текст
 * важнее прежнего, вложения объединяются без дублей по `localId`, а свежесть берётся большая.
 * Отсутствующий источник — no-op; пустой переносимый черновик просто исчезает.
 */
internal fun Map<String, Draft>.withMoved(from: String, to: String, updatedAt: Long): Map<String, Draft> {
    val moving = this[from] ?: return this
    if (moving.isEmpty) return this - from

    val source = moving.copy(sessionId = to)
    val existing = this[to]
    val merged = if (existing == null) {
        source.copy(updatedAt = updatedAt)
    } else {
        Draft(
            sessionId = to,
            agentId = source.agentId ?: existing.agentId,
            text = source.text.ifBlank { existing.text },
            attachments = (existing.attachments + source.attachments).distinctBy { it.localId },
            updatedAt = maxOf(existing.updatedAt, updatedAt),
        )
    }
    return (this - from) + (to to merged)
}

/**
 * Найти вложение по `localId` во всех черновиках и применить к нему [transform]. Ключ черновика при
 * этом мог уже смениться — поэтому поиск идёт по всей карте, а не по исходной сессии.
 */
internal fun Map<String, Draft>.withAttachmentPatched(
    localId: String,
    transform: (PendingAttachment) -> PendingAttachment,
): Map<String, Draft> {
    if (values.none { draft -> draft.attachments.any { it.localId == localId } }) return this
    return mapValues { (_, draft) ->
        if (draft.attachments.none { it.localId == localId }) {
            draft
        } else {
            draft.copy(
                attachments = draft.attachments.map {
                    if (it.localId == localId) transform(it) else it
                }
            )
        }
    }
}
