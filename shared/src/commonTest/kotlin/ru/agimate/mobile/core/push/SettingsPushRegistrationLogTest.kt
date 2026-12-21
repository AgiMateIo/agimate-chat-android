package ru.agimate.mobile.core.push

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import ru.agimate.mobile.testing.InMemorySettingsStore

/**
 * Памятка подтверждений и карантин отозванных токенов в общем [ru.agimate.mobile.core.platform.SettingsStore]:
 * имена файла и ключей — часть формата хранения и переживают обновление.
 */
class SettingsPushRegistrationLogTest {

    private val file = "push"
    private val settings = InMemorySettingsStore()
    private val log = SettingsPushRegistrationLog(settings)

    @Test
    fun `confirmation round-trips through the push settings file`() {
        val confirmation = PushConfirmation(
            session = "s-1",
            tokens = mapOf("rustore" to "T-1", "firebase" to "F-1"),
            at = 123_456L,
        )

        log.write(confirmation)

        assertEquals(confirmation, log.read())
        assertEquals("s-1", settings.getString(file, "session"))
        assertEquals(123_456L, settings.getLong(file, "confirmed_at"))
        assertNotNull(settings.getString(file, "tokens"))
    }

    @Test
    fun `forget clears confirmation but keeps the revocation quarantine`() {
        val revocation = PushRevocation(tokens = mapOf("rustore" to "T-1"), at = 500L)
        log.write(PushConfirmation(session = "s-1", tokens = mapOf("rustore" to "T-1"), at = 100L))
        log.writeRevocation(revocation)

        log.forget()

        assertNull(log.read())
        assertNull(settings.getString(file, "session"))
        assertNull(settings.getString(file, "tokens"))
        assertEquals(0L, settings.getLong(file, "confirmed_at", 0L))
        assertEquals(revocation, log.readRevocation())
        assertNotNull(settings.getString(file, "revoked_tokens"))
        assertEquals(500L, settings.getLong(file, "revoked_at"))
    }

    @Test
    fun `revocation round-trips and can be cleared`() {
        val revocation = PushRevocation(tokens = mapOf("rustore" to "T-1"), at = 500L)

        log.writeRevocation(revocation)

        assertEquals(revocation, log.readRevocation())
        assertEquals(500L, settings.getLong(file, "revoked_at"))

        log.writeRevocation(null)

        assertNull(log.readRevocation())
        assertNull(settings.getString(file, "revoked_tokens"))
        assertEquals(0L, settings.getLong(file, "revoked_at", 0L))
    }

    @Test
    fun `incomplete or malformed records read as absent`() {
        settings.putString(file, "session", "s-1")
        assertNull(log.read())

        settings.putLong(file, "confirmed_at", 100L)
        assertNull(log.read())

        settings.putString(file, "tokens", "not json")
        assertNull(log.read())

        settings.putString(file, "tokens", """{"rustore":"T-1"}""")
        assertEquals(
            PushConfirmation(session = "s-1", tokens = mapOf("rustore" to "T-1"), at = 100L),
            log.read(),
        )

        settings.putLong(file, "revoked_at", 200L)
        settings.putString(file, "revoked_tokens", "not json")
        assertNull(log.readRevocation())

        settings.putString(file, "revoked_tokens", """{"rustore":"T-0"}""")
        assertEquals(
            PushRevocation(tokens = mapOf("rustore" to "T-0"), at = 200L),
            log.readRevocation(),
        )
    }
}
