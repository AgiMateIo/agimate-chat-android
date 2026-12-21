package ru.agimate.mobile.data.drafts

import io.ktor.client.HttpClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import ru.agimate.mobile.core.network.jsonResponse
import ru.agimate.mobile.core.network.mockClient
import ru.agimate.mobile.core.platform.SecretCipher
import ru.agimate.mobile.core.platform.UploadSource
import ru.agimate.mobile.data.files.AttachmentUploader
import ru.agimate.mobile.data.files.FilesApi
import ru.agimate.mobile.data.files.FilesRepository
import ru.agimate.mobile.data.files.PendingAttachment
import ru.agimate.mobile.testing.FakeSecretCipher
import ru.agimate.mobile.testing.InMemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Хранилище черновиков в общем коде: те же имена файла и ключа, тот же формат шифротекста и та же
 * логика записи, что и раньше, но поверх [ru.agimate.mobile.core.platform.SettingsStore] и
 * [SecretCipher] — поэтому проверяется без Android и Keystore.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DraftStoreTest {

    private val file = "agimate.drafts"
    private val key = "drafts"
    private val alias = "agimate.drafts.key"

    private fun uploader(
        client: HttpClient = mockClient({ jsonResponse("""{"response":{"id":"agf_1"}}""") }),
    ): AttachmentUploader = AttachmentUploader(FilesRepository(FilesApi(client)))

    private fun TestScope.store(
        settings: InMemorySettingsStore,
        cipher: SecretCipher = FakeSecretCipher(),
        uploader: AttachmentUploader = uploader(),
    ): DraftStore = DraftStore(
        settings = settings,
        cipher = cipher,
        uploader = uploader,
        scope = backgroundScope,
    )

    @Test
    fun `stored payload is decrypted on load`() = runTest {
        val cipher = FakeSecretCipher()
        val payload = DraftCodec.encode(
            listOf(
                Draft(
                    sessionId = "s-1",
                    agentId = "a-1",
                    text = "привет",
                    attachments = listOf(
                        PendingAttachment(
                            localId = "l-1",
                            name = "чек.png",
                            mime = "image/png",
                            sizeBytes = 10,
                            fileId = "agf_1",
                            uploading = false,
                        )
                    ),
                    updatedAt = 7,
                )
            )
        )
        val settings = InMemorySettingsStore()
        settings.putString(file, key, cipher.encrypt(alias, payload), sync = true)

        val store = store(settings, cipher)

        val draft = assertNotNull(store.draft("s-1"))
        assertEquals("привет", draft.text)
        assertEquals("a-1", draft.agentId)
        assertEquals("agf_1", draft.attachments.single().fileId)
        assertEquals(draft, store.drafts.value["s-1"])
    }

    @Test
    fun `setText persists an encrypted payload after the debounce`() = runTest {
        val settings = InMemorySettingsStore()
        val cipher = FakeSecretCipher()
        val store = store(settings, cipher)

        store.setText("s-1", "a-1", "набрано")
        runCurrent()
        assertNull(settings.getString(file, key))

        advanceTimeBy(500)
        runCurrent()

        val encoded = assertNotNull(settings.getString(file, key))
        val raw = assertNotNull(cipher.decrypt(alias, encoded))
        assertEquals("набрано", DraftCodec.decode(raw)["s-1"]?.text)
        assertEquals("набрано", store.draft("s-1")?.text)
    }

    @Test
    fun `clear removes the stored key synchronously`() = runTest {
        val settings = InMemorySettingsStore()
        val store = store(settings)
        store.setText("s-1", "a-1", "набрано")
        advanceTimeBy(500)
        runCurrent()
        assertNotNull(settings.getString(file, key))

        store.clear()

        assertNull(settings.getString(file, key))
        assertTrue(store.drafts.value.isEmpty())
    }

    @Test
    fun `move carries the draft to the new key`() = runTest {
        val settings = InMemorySettingsStore()
        val cipher = FakeSecretCipher()
        val store = store(settings, cipher)
        store.setText("draft:a-1", "a-1", "привет")

        store.move("draft:a-1", "s-1")

        assertNull(store.draft("draft:a-1"))
        val moved = assertNotNull(store.draft("s-1"))
        assertEquals("привет", moved.text)
        assertEquals("a-1", moved.agentId)

        advanceTimeBy(500)
        runCurrent()
        val encoded = assertNotNull(settings.getString(file, key))
        val raw = assertNotNull(cipher.decrypt(alias, encoded))
        val stored = DraftCodec.decode(raw)
        assertNull(stored["draft:a-1"])
        assertEquals("привет", stored["s-1"]?.text)
    }

    @Test
    fun `unreadable ciphertext removes the key and yields an empty map`() = runTest {
        val settings = InMemorySettingsStore()
        settings.putString(file, key, "не расшифровать", sync = true)

        val store = store(settings)

        assertTrue(store.drafts.value.isEmpty())
        assertNull(settings.getString(file, key))
    }

    @Test
    fun `an encrypt failure drops the key and retries`() = runTest {
        val settings = InMemorySettingsStore()
        val cipher = FlakyCipher()
        val store = store(settings, cipher)

        store.setText("s-1", "a-1", "текст")
        advanceTimeBy(500)
        runCurrent()

        assertEquals(listOf(alias), cipher.dropped)
        val encoded = assertNotNull(settings.getString(file, key))
        val raw = assertNotNull(cipher.decrypt(alias, encoded))
        assertEquals("текст", DraftCodec.decode(raw)["s-1"]?.text)
    }

    @Test
    fun `attaching uploads the file and patches the attachment in place`() = runTest {
        val client = mockClient({ jsonResponse("""{"response":{"id":"agf_1"}}""") })
        val store = store(InMemorySettingsStore(), uploader = uploader(client))

        store.attach(
            sessionId = "draft:a-1",
            agentId = "a-1",
            items = listOf(
                PendingAttachment(
                    localId = "l-1",
                    name = "чек.png",
                    mime = "image/png",
                    sizeBytes = 3,
                    source = FakeUploadSource(byteArrayOf(1, 2, 3)),
                )
            ),
        )
        runCurrent()

        val attachment = store.draft("draft:a-1")?.attachments?.single()
        assertEquals("agf_1", attachment?.fileId)
        assertEquals(false, attachment?.uploading)
        assertNull(attachment?.error)
    }

    @Test
    fun `a failed upload leaves the attachment with an error`() = runTest {
        val store = store(InMemorySettingsStore())

        store.attach(
            sessionId = "draft:a-1",
            agentId = "a-1",
            items = listOf(
                PendingAttachment(
                    localId = "l-1",
                    name = "чек.png",
                    mime = "image/png",
                    sizeBytes = 3,
                    source = FakeUploadSource(failure = IllegalStateException("unreadable")),
                )
            ),
        )
        runCurrent()

        val attachment = store.draft("draft:a-1")?.attachments?.single()
        assertNull(attachment?.fileId)
        assertFalse(attachment!!.uploading)
        assertNotNull(attachment.error)
    }

    private class FakeUploadSource(
        private val bytes: ByteArray = ByteArray(0),
        private val failure: Throwable? = null,
    ) : UploadSource {
        override val name: String = "чек.png"
        override val mime: String? = "image/png"
        override val sizeBytes: Long = bytes.size.toLong()

        override suspend fun readBytes(): ByteArray {
            failure?.let { throw it }
            return bytes
        }
    }

    /** Первая попытка шифрования падает, как больной Keystore; после перевыпуска ключа — успех. */
    private class FlakyCipher : SecretCipher {
        var failNext = true
        val dropped = mutableListOf<String>()

        override fun encrypt(alias: String, plain: String): String {
            if (failNext) {
                failNext = false
                throw IllegalStateException("keystore busy")
            }
            return PREFIX + plain
        }

        override fun decrypt(alias: String, encoded: String): String? =
            if (encoded.startsWith(PREFIX)) encoded.removePrefix(PREFIX) else null

        override fun dropKey(alias: String) {
            dropped += alias
        }

        private companion object {
            const val PREFIX = "flaky:"
        }
    }
}
