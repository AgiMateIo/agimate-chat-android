package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Временная desktop-реализация фазы 4: [SecretCipher] на AES-256-GCM с JCA и ключом в файле.
 *
 * Формат шифротекста повторяет Android, чтобы хранилища были устроены одинаково:
 * `base64(1 байт длины IV + IV + ciphertext)`, стандартный Base64 с padding. Ключ на alias
 * лежит в `~/.agimate/keys/<hash alias>` с правами только владельца (`rw-------`): каталог
 * создаётся с `rwx------`, ключ — во временном файле с `CREATE_NEW` + `NOFOLLOW_LINKS` и
 * `rw-------` и переносится на место атомарно, без окна с доступным другим ключом. На ФС без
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
        val tmp = keysDir.resolve(".${target.fileName}.${UUID.randomUUID()}.tmp")
        try {
            // Временный файл создаётся сразу с правами владельца (на POSIX — атрибутом при
            // создании), а на место ключ встаёт атомарным переносом: окна, в котором ключ
            // доступен другим, нет.
            val options = setOf(
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS,
            )
            val channel: SeekableByteChannel = if (isPosix) {
                Files.newByteChannel(
                    tmp,
                    options,
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
                )
            } else {
                Files.newByteChannel(tmp, options).also { restrictToOwner(tmp) }
            }
            channel.use { it.write(ByteBuffer.wrap(key)) }

            return try {
                try {
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp, target)
                }
                key
            } catch (_: FileAlreadyExistsException) {
                // Другой процесс успел создать ключ — пользуемся им, свой не навязываем.
                readKey(alias) ?: throw IllegalStateException("Ключ не создан и не прочитан: $alias")
            }
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
        }
    }

    private fun readKey(alias: String): ByteArray? {
        val target = keyFile(alias)
        if (Files.isSymbolicLink(target)) return null
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) return null
        val bytes = runCatching { Files.readAllBytes(target) }.getOrNull() ?: return null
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
    }
}
