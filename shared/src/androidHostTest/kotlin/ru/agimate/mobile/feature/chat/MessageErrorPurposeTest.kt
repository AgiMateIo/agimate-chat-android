package ru.agimate.mobile.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.agimate.mobile.shared.generated.resources.*

/**
 * Локализация `purpose` у кво́ты CAP+LLM: бэкенд присылает имена enum верхним регистром.
 */
class MessageErrorPurposeTest {

    @Test
    fun `canonical uppercase purposes map to their resource ids`() {
        assertEquals(Res.string.chat_error_quota_purpose_chat, quotaPurposeRes("CHAT"))
        assertEquals(Res.string.chat_error_quota_purpose_routine, quotaPurposeRes("ROUTINE"))
        assertEquals(Res.string.chat_error_quota_purpose_image, quotaPurposeRes("IMAGE"))
        assertEquals(Res.string.chat_error_quota_purpose_vision, quotaPurposeRes("VISION"))
        assertEquals(Res.string.chat_error_quota_purpose_audio_in, quotaPurposeRes("AUDIO_IN"))
        assertEquals(Res.string.chat_error_quota_purpose_audio_out, quotaPurposeRes("AUDIO_OUT"))
    }

    @Test
    fun `lowercase aliases and mixed case map to the same resource ids`() {
        assertEquals(Res.string.chat_error_quota_purpose_chat, quotaPurposeRes("chat"))
        assertEquals(Res.string.chat_error_quota_purpose_routine, quotaPurposeRes("routine"))
        assertEquals(Res.string.chat_error_quota_purpose_image, quotaPurposeRes("Image"))
        assertEquals(Res.string.chat_error_quota_purpose_vision, quotaPurposeRes("vision"))
        assertEquals(Res.string.chat_error_quota_purpose_audio_in, quotaPurposeRes("audio_in"))
        assertEquals(Res.string.chat_error_quota_purpose_audio_out, quotaPurposeRes("Audio_Out"))
    }

    @Test
    fun `unknown null or blank purposes have no resource`() {
        assertNull(quotaPurposeRes(null))
        assertNull(quotaPurposeRes(""))
        assertNull(quotaPurposeRes("   "))
        assertNull(quotaPurposeRes("embedding"))
        assertNull(quotaPurposeRes("AUDIO"))
    }
}
