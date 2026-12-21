package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.attribute.UserPrincipal
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Временная desktop-реализация фазы 4: [SecretCipher] на AES-256-GCM с JCA и ключом в файле.
 *
 * Формат шифротекста повторяет Android, чтобы хранилища были устроены одинаково:
 * `base64(1 байт длины IV + IV + ciphertext)`, стандартный Base64 с padding. Ключ на alias
 * лежит в `~/.agimate/keys/<hash alias>` с правами только владельца (`rw-------`): каталог
 * создаётся с `rwx------`, ключ создаётся сразу по целевому имени через `CREATE_NEW` +
 * `NOFOLLOW_LINKS` и атрибут `rw-------` — без временного файла и без гонки замены чужого ключа;
 * если файл уже существует, читается существующий ключ. Перед чтением ключ обязан быть обычным
 * файлом (не симлинком), принадлежать владельцу домашнего каталога и на POSIX иметь ровно
 * `rw-------`; при любом несоответствии он считается недоступным (fail-closed). На ФС без
 * POSIX-прав (например, Windows) права выставляются по возможности средствами `java.io.File`,
 * а файл остаётся в профиле пользователя; полноценную защиту каталог данных ОС и права `0600`
 * даст фаза 5.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopSecretCipher @Inject constructor() : SecretCipher {

    private val lock = SynchronizedObject()
    private val random = SecureRandom()
    private val keysDir: Path = Path.of(System.getProperty("user.home"), ".agimate", "keys")

    private val isPosix: Boolean by lazy {
        runCatching { FileSystems.getDefault().supportedFileAttributeViews().contains("posix") }.getOrDefault(false)
    }

    /**
     * Владелец, которому должен принадлежать ключ: владелец домашнего каталога. `null` означает,
     * что владельца определить не удалось, и это закрывает чтение ключей (fail-closed).
     */
    private val expectedOwner: UserPrincipal? by lazy {
        runCatching {
            val home = Path.of(System.getProperty("user.home"))
            Files.getOwner(home, LinkOption.NOFOLLOW_LINKS)
        }.getOrNull()
    }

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
            runCatching { Files.deleteIfExists(keyFile(alias)) }
        }
    }

    private fun loadOrCreateKey(alias: String): ByteArray {
        readKey(alias)?.let { return it }
        ensureKeysDir()
        val key = ByteArray(KEY_BYTES).also { random.nextBytes(it) }
        val target = keyFile(alias)
        // Создаём сразу по целевому пути через CREATE_NEW: атомарно либо наш новый файл с
        // правами владельца, либо FileAlreadyExistsException от параллельно созданного ключа.
        // Временного файла и переноса, который мог бы затереть чужой ключ, нет.
        val options = setOf(
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS,
        )
        val channel: SeekableByteChannel = try {
            if (isPosix) {
                Files.newByteChannel(
                    target,
                    options,
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
                )
            } else {
                Files.newByteChannel(target, options).also { restrictToOwner(target) }
            }
        } catch (_: FileAlreadyExistsException) {
            // Другой процесс успел создать ключ — пользуемся им, свой не навязываем.
            return readKey(alias) ?: throw IllegalStateException("Ключ не создан и не прочитан: $alias")
        }
        try {
            channel.use { it.write(ByteBuffer.wrap(key)) }
        } catch (e: Throwable) {
            runCatching { Files.deleteIfExists(target) }
            throw e
        }
        return key
    }

    private fun readKey(alias: String): ByteArray? {
        val target = keyFile(alias)
        if (Files.isSymbolicLink(target)) return null
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) return null
        if (!isOwnerOnly(target)) return null
        val bytes = runCatching { Files.readAllBytes(target) }.getOrNull() ?: return null
        return bytes.takeIf { it.size == KEY_BYTES }
    }

    /**
     * Владелец и права только у владельца. Ошибка чтения владельца или прав, чужой владелец,
     * любые биты у группы/остальных на POSIX — отказ (fail-closed).
     */
    private fun isOwnerOnly(path: Path): Boolean {
        val expected = expectedOwner ?: return false
        val actual = runCatching { Files.getOwner(path, LinkOption.NOFOLLOW_LINKS) }.getOrNull()
            ?: return false
        if (actual != expected) return false
        if (!isPosix) return true
        val permissions = runCatching {
            Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
        }.getOrNull() ?: return false
        return permissions == OWNER_ONLY_FILE_PERMISSIONS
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
        return keysDir.resolve(name)
    }

    private fun ensureKeysDir() {
        val parent = keysDir.parent
        if (Files.isSymbolicLink(keysDir)) error("Каталог ключей — симлинк: $keysDir")
        if (parent != null && Files.exists(parent, LinkOption.NOFOLLOW_LINKS) &&
            Files.isSymbolicLink(parent)
        ) {
            error("Каталог настроек — симлинк: $parent")
        }
        if (!Files.exists(keysDir, LinkOption.NOFOLLOW_LINKS)) {
            try {
                if (isPosix) {
                    Files.createDirectories(
                        keysDir,
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")),
                    )
                } else {
                    Files.createDirectories(keysDir)
                }
            } catch (_: FileAlreadyExistsException) {
                // Параллельный процесс успел создать каталог — проверим его ниже.
            }
        }
        if (Files.isSymbolicLink(keysDir) || !Files.isDirectory(keysDir, LinkOption.NOFOLLOW_LINKS)) {
            error("Каталог ключей недоступен: $keysDir")
        }
        if (parent != null && Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) {
            restrictDirectory(parent)
        }
        restrictDirectory(keysDir)
    }

    /**
     * Права только владельца. На POSIX — `rw-------`; там, где POSIX-прав нет (Windows), остаётся
     * fallback на `java.io.File`: доступ остальным закрывается, насколько позволяет система.
     */
    private fun restrictToOwner(path: Path) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
        } catch (_: UnsupportedOperationException) {
            val file = path.toFile()
            runCatching {
                file.setReadable(false, false)
                file.setReadable(true, true)
                file.setWritable(false, false)
                file.setWritable(true, true)
            }
        }
    }

    private fun restrictDirectory(path: Path) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"))
        } catch (_: UnsupportedOperationException) {
            val file = path.toFile()
            runCatching {
                file.setReadable(false, false)
                file.setReadable(true, true)
                file.setExecutable(false, false)
                file.setExecutable(true, true)
                file.setWritable(false, false)
                file.setWritable(true, true)
            }
        }
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_ALGORITHM = "AES"
        const val TAG_BITS = 128
        const val KEY_BYTES = 32
        const val HEX = "0123456789abcdef"
        val OWNER_ONLY_FILE_PERMISSIONS = PosixFilePermissions.fromString("rw-------")
    }
}
