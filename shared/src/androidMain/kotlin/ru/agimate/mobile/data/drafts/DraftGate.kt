package ru.agimate.mobile.data.drafts

import ru.agimate.mobile.data.files.PendingAttachment

/**
 * Узкий порт хранилища черновиков для сценария отправки.
 *
 * Чистый Kotlin в `feature/chat` не должен знать ни о `Context`, ни о Keystore: сценарию хватает
 * трёх операций — стереть отправленный черновик, перенести черновик новой сессии на её ключ и
 * вернуть снимок после неудачной отправки. Живёт в `data/drafts`, чтобы `data` не зависела от
 * `feature`.
 */
interface DraftGate {
    fun clear(key: String)

    fun move(from: String, to: String)

    fun restore(
        key: String,
        agentId: String?,
        text: String,
        attachments: List<PendingAttachment>,
    )
}
