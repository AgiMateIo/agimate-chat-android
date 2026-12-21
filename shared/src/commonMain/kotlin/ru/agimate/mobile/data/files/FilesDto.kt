package ru.agimate.mobile.data.files

import kotlinx.serialization.Serializable
import ru.agimate.mobile.core.network.InstantSerializer
import kotlin.time.Instant

@Serializable
data class StoredFileDto(
    val id: String,
    val name: String? = null,
    /** `image | video | audio | file` — выведен сервером из mime. */
    val type: String? = null,
    val mime: String? = null,
    val size: Long = 0,
    val agentId: String? = null,
    val origin: String? = null,
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant? = null,
    @Serializable(with = InstantSerializer::class)
    val expiresAt: Instant? = null,
    /** Подпись выпускается на каждый запрос и живёт минуты — запоминать её нельзя. */
    val url: String? = null,
)
