package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.UserPrincipal
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Desktop-реализация [SecretCipher]: AES-256-GCM на JCA с ключом в файле каталога данных ОС.
 *
 * Формат шифротекста повторяет Android, чтобы хранилища были устроены одинаково:
 * `base64(1 байт длины IV + IV + ciphertext)`, стандартный Base64 с padding. Ключ на alias
 * лежит в `paths.keysDir` (`<dataDir>/keys/<hash alias>`) с правами только владельца:
 * каталог данных и каталог ключей — `0700` (на Windows — DACL только владельцу), ключ —
 * `0600` и создаётся сразу по целевому имени через `CREATE_NEW` + `NOFOLLOW_LINKS` без
 * временного файла и без гонки замены чужого ключа; если файл уже существует, читается
 * существующий ключ. Перед чтением проверяются управляемые каталоги, ключ обязан быть обычным
 * файлом (не симлинком), принадлежать владельцу домашнего каталога и иметь права только
 * владельца; при любом несоответствии он считается недоступным (fail-closed).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopSecretCipher @Inject constructor(
    private val paths: DesktopPaths,
) : SecretCipher {

    private val lock = SynchronizedObject()
    private val random = SecureRandom()

    /**
     * Владелец, которому должен принадлежать ключ: владелец домашнего каталога. `null` означает,
     * что владельца определить не удалось, и это закрывает чтение ключей (fail-closed).
     */
    private val expectedOwner: UserPrincipal? by lazy { DesktopFileSecurity.homeOwner() }

    override fun encrypt(alias: String, plain: String): String = synchronized(lock) {
        val key = loadOrCreateKey(alias)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, KEY_ALGORITHM))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        require(iv.size in 1..255) { "IV длиной ${iv.size} не помещается в байт длины" }
        val packed = ByteArray(1 + iv.size + encrypted.size)
        packed[0] = iv.size.toByte()
        iv.copyInto(packed, 1)
        encrypted.copyInto(packed, 1 + iv.size)
        Base64.getEncoder().encodeToString(packed)
    }

    /**
     * `null`, если ключа нет или расшифровать не удалось: данные повреждены, бэкап приехал с
     * чужого устройства или ключ удалён при выходе. Это не ошибка, а признак «секрета нет».
     * Ошибки владельца, прав, симлинков и каталогов тоже закрывают расшифровку (`null`).
     */
    override fun decrypt(alias: String, encoded: String): String? = runCatching {
        val key = readKey(alias) ?: return@runCatching null
        val packed = Base64.getDecoder().decode(encoded)
        if (packed.isEmpty()) return@runCatching null
        val ivSize = packed[0].toInt() and 0xFF
        if (ivSize == 0 || 1 + ivSize >= packed.size) return@runCatching null
        val iv = packed.copyOfRange(1, 1 + ivSize)
        val body = packed.copyOfRange(1 + ivSize, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, KEY_ALGORITHM), GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(body), Charsets.UTF_8)
    }.getOrNull()

    override fun dropKey(alias: String) {
        synchronized(lock) {
            // Не идём через симлинк-каталог: удаление по чужому пути — не наша операция.
            if (Files.isSymbolicLink(paths.dataDir) || Files.isSymbolicLink(paths.keysDir)) return
            runCatching { Files.deleteIfExists(keyFile(alias)) }
        }
    }

    private fun loadOrCreateKey(alias: String): ByteArray {
        readKey(alias)?.let { return it }
        try {
            DesktopFileSecurity.ensurePrivateDir(paths.dataDir, expectedOwner)
            DesktopFileSecurity.ensurePrivateDir(paths.keysDir, expectedOwner, parentIsManaged = true)
        } catch (e: IOException) {
            throw IllegalStateException("Не удалось подготовить каталог ключей: ${paths.keysDir}", e)
        } catch (e: SecurityException) {
            throw IllegalStateException("Не удалось подготовить каталог ключей: ${paths.keysDir}", e)
        }
        val key = ByteArray(KEY_BYTES).also { random.nextBytes(it) }
        val target = keyFile(alias)
        // Создаём сразу по целевому пути через CREATE_NEW: атомарно либо наш новый файл с
        // правами владельца, либо FileAlreadyExistsException от параллельно созданного ключа.
        // Временного файла и переноса, который мог бы затереть чужой ключ, нет.
        val channel: SeekableByteChannel = try {
            DesktopFileSecurity.createPrivateFile(target)
        } catch (_: FileAlreadyExistsException) {
            // Другой процесс успел создать ключ — пользуемся им, свой не навязываем.
            return readKey(alias) ?: throw IllegalStateException("Ключ не создан и не прочитан: $alias")
        } catch (e: IOException) {
            throw IllegalStateException("Не удалось создать ключ: $alias", e)
        } catch (e: SecurityException) {
            throw IllegalStateException("Не удалось создать ключ: $alias", e)
        }
        try {
            channel.use { it.write(ByteBuffer.wrap(key)) }
        } catch (e: Throwable) {
            runCatching { Files.deleteIfExists(target) }
            if (e is IOException || e is SecurityException) {
                throw IllegalStateException("Не удалось записать ключ: $alias", e)
            }
            throw e
        }
        return key
    }

    private fun readKey(alias: String): ByteArray? {
        val target = keyFile(alias)
        val bytes = runCatching {
            DesktopFileSecurity.readPrivateFile(
                target,
                expectedOwner,
                privateDirs = listOf(paths.dataDir, paths.keysDir),
            )
        }.getOrNull() ?: return null
        return bytes.takeIf { it.size == KEY_BYTES }
    }

    private fun keyFile(alias: String): Path {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(alias.toByteArray(Charsets.UTF_8))
        val name = buildString(digest.size * 2) {
            digest.forEach {
                val value = it.toInt() and 0xFF
                append(HEX[value shr 4])
                append(HEX[value and 0x0F])
            }
        }
        return paths.keysDir.resolve(name)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_ALGORITHM = "AES"
        const val TAG_BITS = 128
        const val KEY_BYTES = 32
        const val HEX = "0123456789abcdef"
    }
}
