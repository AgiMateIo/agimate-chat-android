package ru.agimate.mobile.data.user

import kotlinx.serialization.Serializable
import ru.agimate.mobile.core.network.InstantSerializer
import kotlin.time.Instant

/**
 * Роль аккаунта. Новый аккаунт заводится с [GUEST] и до одобрения администратором в продукт не
 * попадает — это не ошибка авторизации: вход прошёл, токены выданы, а агентов завести нельзя.
 */
enum class UserRole {
    GUEST, USER, ADMIN, UNKNOWN;

    val approved: Boolean get() = this == USER || this == ADMIN

    companion object {
        fun parse(raw: String?): UserRole =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNKNOWN
    }
}

@Serializable
data class UserDto(
    val id: String,
    val email: String? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val displayName: String? = null,
    val role: String? = null,
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant? = null,
)

data class UserProfile(
    val id: String,
    val email: String?,
    val displayName: String,
    val role: UserRole,
) {
    companion object {
        fun from(dto: UserDto): UserProfile = UserProfile(
            id = dto.id,
            email = dto.email,
            displayName = listOfNotNull(
                dto.displayName?.takeIf { it.isNotBlank() },
                listOfNotNull(dto.firstName, dto.lastName).joinToString(" ").takeIf { it.isNotBlank() },
                dto.email,
            ).firstOrNull().orEmpty(),
            role = UserRole.parse(dto.role),
        )
    }
}

/**
 * Подписка **этого** входа на уведомления.
 *
 * Записей у живого устройства бывает две-три, и это норма: когда транспорт выдаёт новый токен,
 * прежняя живёт до ответа транспорта «такого токена нет» или до планового смёта, и до тех пор
 * уведомления уходят на обе. Ошибкой это считать не надо, чистить — тоже: своего эндпойнта нет.
 */
@Serializable
data class PushSubscriptionDto(
    /** `RUSTORE`, `FIREBASE` или `HMS`. */
    val provider: String? = null,
    /**
     * Первые 8 символов токена и многоточие. Целиком токен не отдаётся никому, включая владельца:
     * сверять можно только начало, отправлять обратно в API — некуда.
     */
    val maskedToken: String? = null,
    @Serializable(with = InstantSerializer::class)
    val lastSeenAt: Instant? = null,
)

@Serializable
data class DeviceSessionDto(
    val id: String,
    /** `NATIVE` или `WEB` — браузерные входы видны в том же списке. */
    val client: String? = null,
    val deviceLabel: String? = null,
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant? = null,
    @Serializable(with = InstantSerializer::class)
    val lastSeenAt: Instant? = null,
    /** Пустой список — уведомления на это устройство не идут: сервер не знает, куда слать. */
    val push: List<PushSubscriptionDto> = emptyList(),
)
