package ru.agimate.mobile.feature.chat

import org.jetbrains.compose.resources.StringResource
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Канонические значения `purpose` — имена enum бэкенда (`CHAT`, `AUDIO_IN`, …), но строчные
 * алиасы тоже принимаем: дескриптор могут прислать старый сервер или тест.
 */
internal fun quotaPurposeRes(purpose: String?): StringResource? = when (purpose?.uppercase()) {
    "CHAT" -> Res.string.chat_error_quota_purpose_chat
    "ROUTINE" -> Res.string.chat_error_quota_purpose_routine
    "IMAGE" -> Res.string.chat_error_quota_purpose_image
    "VISION" -> Res.string.chat_error_quota_purpose_vision
    "AUDIO_IN" -> Res.string.chat_error_quota_purpose_audio_in
    "AUDIO_OUT" -> Res.string.chat_error_quota_purpose_audio_out
    else -> null
}
