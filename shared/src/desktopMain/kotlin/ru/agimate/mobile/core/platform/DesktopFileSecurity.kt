package ru.agimate.mobile.core.platform

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.SeekableByteChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.attribute.UserPrincipal
import java.util.UUID

/**
 * Fail-closed операции с приватными файлами desktop-хранилищ: настройки, ключи, кэш и загрузки.
 *
 * Общие правила для всех операций:
 * - симлинки в самом управляемом каталоге отвергаются всегда; непосредственный родитель
 *   проверяется на симлинк только когда он тоже управляемый (например, `keysDir` → `dataDir`
 *   или слот кэша → `cacheDir`): `~/Downloads` — родитель чужой и может быть симлинком. Всю
 *   цепочку предков до корня не проверяем — на macOS `/var` и `/tmp` сами являются симлинками на
 *   `/private`, и такая проверка ломала бы любой временный каталог;
 * - владелец должен совпадать с ожидаемым (владельцем `user.home`); если владельца определить не
 *   удалось, доступ закрыт;
 * - на POSIX каталоги обязаны иметь ровно `rwx------`, файлы — ровно `rw-------`; на Windows
 *   вместо POSIX-прав DACL заменяется единственной `ALLOW`-записью владельца, а при чтении
 *   отвергается любой `ALLOW` для чужого принципала;
 * - ошибки смены прав не проглатываются: это отказ, а не пожелание.
 *
 * Семантика проверки каталогов разведена намеренно: [ensurePrivateDir] — для записи (создаёт
 * отсутствующий каталог и сужает права существующего), [verifyPrivateDir] — только для чтения
 * (ничего не создаёт и не чинит).
 */
internal object DesktopFileSecurity {

    private val isPosix: Boolean by lazy {
        runCatching { FileSystems.getDefault().supportedFileAttributeViews().contains("posix") }
            .getOrDefault(false)
    }

    private val FILE_PERMISSIONS: Set<PosixFilePermission> =
        PosixFilePermissions.fromString("rw-------")
    private val DIR_PERMISSIONS: Set<PosixFilePermission> =
        PosixFilePermissions.fromString("rwx------")

    private const val READ_BUFFER_BYTES = 8 * 1024

    /**
     * Владелец домашнего каталога пользователя: эталон для проверки владельцев хранилищ.
     * `null` означает, что владельца определить не удалось, и закрывает доступ (fail-closed).
     */
    fun homeOwner(): UserPrincipal? = runCatching {
        val raw = System.getProperty("user.home")?.takeIf { it.isNotBlank() }
            ?: return@runCatching null
        val home = Path.of(raw)
        if (!home.isAbsolute) return@runCatching null
        Files.getOwner(home, LinkOption.NOFOLLOW_LINKS)
    }.getOrNull()

    /**
     * Каталог для чтения: обязан существовать, быть настоящим каталогом (не симлинком),
     * принадлежать ожидаемому владельцу и на POSIX иметь ровно `rwx------`. Ничего не создаёт
     * и не чинит. [parentIsManaged] включает проверку непосредственного родителя на симлинк —
     * только для вложенных управляемых каталогов (`keysDir` под `dataDir`, слот кэша под
     * `cacheDir`), но не для `~/Downloads/AgiMate` под чужим `~/Downloads`.
     */
    fun verifyPrivateDir(
        dir: Path,
        expectedOwner: UserPrincipal?,
        parentIsManaged: Boolean = false,
    ) {
        rejectSymlinkedPath(dir, parentIsManaged)
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS) ||
            !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
        ) {
            fail("Каталог недоступен: $dir")
        }
        verifyOwner(dir, expectedOwner)
        verifyPermissions(dir, DIR_PERMISSIONS, "каталога")
    }

    /**
     * Каталог для записи: отсутствующий создаётся с `0700`, существующий проверяется на отсутствие
     * симлинка и владельца и сужается до `0700`. Ошибка смены прав — исключение.
     * [parentIsManaged] — см. [verifyPrivateDir].
     */
    fun ensurePrivateDir(
        dir: Path,
        expectedOwner: UserPrincipal?,
        parentIsManaged: Boolean = false,
    ) {
        rejectSymlinkedPath(dir, parentIsManaged)
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            createPrivateDirectories(dir)
            rejectSymlinkedPath(dir, parentIsManaged)
        }
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            fail("Путь не каталог: $dir")
        }
        verifyOwner(dir, expectedOwner)
        restrictDirectoryToOwner(dir)
        verifyPermissions(dir, DIR_PERMISSIONS, "каталога")
    }

    /**
     * Синхронная атомарная запись файла: временный `.<random>.part` в том же каталоге создаётся
     * эксклюзивно с `0600`, заполняется [write] и переносится на цель с заменой. Временный файл
     * удаляется в `finally` при любом исходе.
     */
    fun writePrivateAtomically(
        target: Path,
        expectedOwner: UserPrincipal?,
        write: (OutputStream) -> Unit,
    ) {
        val parent = target.parent ?: fail("Путь без родительского каталога: $target")
        ensurePrivateDir(parent, expectedOwner)
        if (Files.isSymbolicLink(target)) fail("Цель — симлинк: $target")
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
        ) {
            fail("Цель не обычный файл: $target")
        }
        val temp = parent.resolve(".${UUID.randomUUID()}.part")
        try {
            createPrivateFile(temp).use { channel ->
                Channels.newOutputStream(channel).use { output ->
                    write(output)
                    output.flush()
                }
            }
            moveAtomically(temp, target, replace = true)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    /**
     * Чтение приватного файла. Отсутствующая цель — `null` до проверки каталогов: первый запуск
     * на чистом профиле читает отсутствующие настройки/ключи, ничего не создавая.
     *
     * Если файл есть, сначала проверяются все управляемые каталоги из [privateDirs] (родитель
     * каталога проверяется на симлинк, только если он сам входит в [privateDirs]).
     *
     * Чтение сужает окно TOCTOU, но не устраняет его полностью: до открытия снимается `fileKey`
     * атрибутов `NOFOLLOW_LINKS`, файл открывается через `NOFOLLOW_LINKS`, после открытия
     * атрибуты читаются ещё раз и `fileKey` обязан совпасть; без `fileKey` чтение запрещено
     * (fail-closed). Затем проверяются обычный файл, владелец и права только владельца,
     * `fileKey` проверяется ещё раз прямо перед чтением байт из открытого канала. Владелец и
     * права читаются по пути, а не по открытому дескриптору: подменить файл между этими
     * проверками может только процесс с правом записи в управляемый каталог, а он `0700`, то есть
     * принадлежит тому же пользователю; `fileKey` при этом не даёт подменить уже открытый файл.
     */
    fun readPrivateFile(
        target: Path,
        expectedOwner: UserPrincipal?,
        privateDirs: List<Path> = listOfNotNull(target.parent),
    ): ByteArray? {
        if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) return null
        for (dir in privateDirs) {
            verifyPrivateDir(
                dir,
                expectedOwner,
                parentIsManaged = privateDirs.any { it == dir.parent },
            )
        }
        if (Files.isSymbolicLink(target)) fail("Файл — симлинк: $target")
        val initial = readAttributes(target)
        if (!initial.isRegularFile) fail("Не обычный файл: $target")
        if (initial.fileKey() == null) fail("fileKey недоступен: $target")
        val channel = Files.newByteChannel(
            target,
            setOf<OpenOption>(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS),
        )
        return channel.use { open ->
            val opened = readAttributes(target)
            if (!sameFileIdentity(initial, opened)) {
                fail("Файл подменён во время открытия: $target")
            }
            verifyOwner(target, expectedOwner)
            verifyPermissions(target, FILE_PERMISSIONS, "файла")
            val recheck = readAttributes(target)
            if (!sameFileIdentity(initial, recheck)) {
                fail("Файл подменён во время проверки: $target")
            }
            readAll(open)
        }
    }

    /**
     * Совпадает ли пара атрибутов с одним и тем же обычным файлом. `fileKey` обязателен: на
     * файловой системе, где его нет, подтвердить неизменность открытого файла нельзя.
     */
    fun sameFileIdentity(initial: BasicFileAttributes, current: BasicFileAttributes): Boolean {
        if (!initial.isRegularFile || !current.isRegularFile) return false
        val initialKey = initial.fileKey() ?: return false
        val currentKey = current.fileKey() ?: return false
        return initialKey == currentKey
    }

    private fun readAttributes(path: Path): BasicFileAttributes = try {
        Files.readAttributes(
            path,
            BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS,
        )
    } catch (e: IOException) {
        fail("Не удалось прочитать атрибуты файла: $path: ${e.message}")
    }

    /**
     * Создаёт файл сразу по целевому имени через `CREATE_NEW` + `WRITE` + `NOFOLLOW_LINKS` с
     * правами `rw-------` (на Windows — DACL только владельцу). Без временного файла и без
     * замены: если имя уже занято (в том числе симлинком или параллельно созданным ключом),
     * бросает [FileAlreadyExistsException].
     */
    fun createPrivateFile(path: Path): SeekableByteChannel {
        val options: Set<OpenOption> = setOf(
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS,
        )
        if (isPosix) {
            return Files.newByteChannel(
                path,
                options,
                PosixFilePermissions.asFileAttribute(FILE_PERMISSIONS),
            )
        }
        val channel = Files.newByteChannel(path, options)
        try {
            restrictFileToOwner(path)
        } catch (e: Throwable) {
            runCatching { channel.close() }
            runCatching { Files.deleteIfExists(path) }
            throw e
        }
        return channel
    }

    /** Оставляет у файла права только владельца (`rw-------` на POSIX, DACL — на Windows). */
    fun restrictFileToOwner(path: Path) {
        if (Files.isSymbolicLink(path)) fail("Файл — симлинк: $path")
        if (isPosix) {
            Files.setPosixFilePermissions(path, FILE_PERMISSIONS)
        } else {
            restrictToOwner(path, directory = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
        }
    }

    /** Проверяет, что владелец пути совпадает с [expectedOwner]. */
    fun verifyOwner(path: Path, expectedOwner: UserPrincipal?) {
        val expected = expectedOwner ?: fail("Владелец не определён: $path")
        val actual = try {
            Files.getOwner(path, LinkOption.NOFOLLOW_LINKS)
        } catch (e: IOException) {
            fail("Не удалось прочитать владельца: $path: ${e.message}")
        }
        if (actual != expected) {
            fail("Владелец не совпадает: $path")
        }
    }

    /**
     * Атомарный перенос [part] на [target]. При `replace = true` цель заменяется (с fallback без
     * `ATOMIC_MOVE`, если ФС не умеет атомарный перенос). При `replace = false` существующая цель
     * не трогается: бросается [FileAlreadyExistsException], чтобы вызывающий выбрал другое имя.
     * После переноса цель обязана быть обычным файлом и получает права только владельца.
     *
     * Без замены используется жёсткая ссылка: `rename` на POSIX заменяет существующую цель даже
     * без `REPLACE_EXISTING` (таково поведение `ATOMIC_MOVE`), поэтому проверка «цель ещё не
     * занята» + `rename` оставляли гонку двух сохраняющих процессы. Создание ссылки атомарно
     * отвечает `EEXIST`, если имя уже занято. Если ФС жёсткие ссылки не поддерживает, остаётся
     * прежний перенос без замены — с той же, более узкой, гонкой.
     */
    fun moveAtomically(part: Path, target: Path, replace: Boolean) {
        if (Files.isSymbolicLink(target)) fail("Цель — симлинк: $target")
        if (!replace && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw FileAlreadyExistsException(target.toString())
        }
        if (replace) {
            try {
                Files.move(
                    part,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } else {
            val linked = try {
                Files.createLink(target, part)
                true
            } catch (_: FileAlreadyExistsException) {
                throw FileAlreadyExistsException(target.toString())
            } catch (_: UnsupportedOperationException) {
                false
            } catch (_: IOException) {
                false
            }
            if (linked) {
                Files.delete(part)
            } else {
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    throw FileAlreadyExistsException(target.toString())
                }
                Files.move(part, target)
            }
        }
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            runCatching { Files.deleteIfExists(target) }
            fail("Цель не обычный файл: $target")
        }
        restrictFileToOwner(target)
    }

    // ---------------------------------------------------------------- внутреннее

    /**
     * Создаёт отсутствующие компоненты пути от первого недостающего предка до [dir], каждому
     * сразу давая права только владельца. `Files.createDirectories(dir, attrs)` применил бы
     * атрибуты только к последнему каталогу, а промежуточные создал бы с umask по умолчанию.
     */
    private fun createPrivateDirectories(dir: Path) {
        val missing = ArrayDeque<Path>()
        var current: Path? = dir
        while (current != null && !Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
            missing.addFirst(current)
            current = current.parent
        }
        for (path in missing) {
            try {
                if (isPosix) {
                    Files.createDirectory(path, PosixFilePermissions.asFileAttribute(DIR_PERMISSIONS))
                } else {
                    Files.createDirectory(path)
                    restrictDirectoryToOwner(path)
                }
            } catch (_: FileAlreadyExistsException) {
                // Параллельный процесс успел создать каталог — проверим цель ниже.
            }
        }
    }

    private fun rejectSymlinkedPath(dir: Path, parentIsManaged: Boolean) {
        if (Files.isSymbolicLink(dir)) fail("Путь — симлинк: $dir")
        if (!parentIsManaged) return
        val parent = dir.parent
        if (parent != null && Files.isSymbolicLink(parent)) fail("Родитель пути — симлинк: $parent")
    }

    private fun verifyPermissions(
        path: Path,
        expected: Set<PosixFilePermission>,
        kind: String,
    ) {
        if (isPosix) {
            val actual = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
            if (actual != expected) {
                fail("Права $kind должны быть только у владельца: $path ($actual)")
            }
        } else {
            verifyOwnerOnlyAcl(path, kind)
        }
    }

    /**
     * На Windows проверяет, что DACL непуст и состоит только из `ALLOW`-записей владельца
     * файла/каталога: чужие `ALLOW`, любые `DENY` (включая `DENY` владельцу) и пустой ACL
     * отвергаются. Если ACL-представление недоступно, проверять нечего.
     */
    private fun verifyOwnerOnlyAcl(path: Path, kind: String) {
        val view = try {
            Files.getFileAttributeView(
                path,
                AclFileAttributeView::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
        } catch (_: UnsupportedOperationException) {
            null
        } ?: return
        val owner = Files.getOwner(path, LinkOption.NOFOLLOW_LINKS)
        if (!aclIsOwnerOnly(view.acl, owner)) fail("ACL $kind открыт не только владельцу: $path")
    }

    /**
     * Пригодность DACL для чтения: ровно `ALLOW` владельца, без чужих записей и без `DENY`.
     * Вынесено отдельно от [verifyOwnerOnlyAcl], чтобы логика проверялась на любой ОС.
     */
    internal fun aclIsOwnerOnly(entries: List<AclEntry>, owner: UserPrincipal): Boolean =
        entries.isNotEmpty() && entries.all { entry ->
            entry.type() == AclEntryType.ALLOW && entry.principal() == owner
        }

    private fun restrictDirectoryToOwner(dir: Path) {
        if (isPosix) {
            Files.setPosixFilePermissions(dir, DIR_PERMISSIONS)
        } else {
            restrictToOwner(dir, directory = true)
        }
    }

    /**
     * Не-POSIX путь: если есть ACL-представление, DACL заменяется единственной `ALLOW`-записью
     * владельца с полным набором разрешений; для каталога запись наследуется файлами и
     * подкаталогами (`OBJECT_INHERIT` + `CONTAINER_INHERIT`). Иначе — fallback на
     * `java.io.File`, и неудача смены прав является ошибкой.
     */
    private fun restrictToOwner(path: Path, directory: Boolean) {
        val view = try {
            Files.getFileAttributeView(
                path,
                AclFileAttributeView::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
        } catch (_: UnsupportedOperationException) {
            null
        }
        if (view != null) {
            val owner = Files.getOwner(path, LinkOption.NOFOLLOW_LINKS)
            val builder = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(AclEntryPermission.values().toSet())
            if (directory) {
                // В терминах Windows: OBJECT_INHERIT + CONTAINER_INHERIT; в Java-API это
                // FILE_INHERIT (наследование файлами) и DIRECTORY_INHERIT (подкаталогами).
                builder.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
            }
            view.acl = listOf(builder.build())
            return
        }
        val file = path.toFile()
        // Вызываем все операции без короткого замыкания: иначе ранний отказ оставил бы,
        // например, executable-бит у файла, хотя итог всё равно ошибка.
        val readableCleared = file.setReadable(false, false)
        val readableOwner = file.setReadable(true, true)
        val writableCleared = file.setWritable(false, false)
        val writableOwner = file.setWritable(true, true)
        val executableCleared = file.setExecutable(false, false)
        val executableOwner = if (directory) file.setExecutable(true, true) else true
        if (!(readableCleared && readableOwner && writableCleared && writableOwner &&
                executableCleared && executableOwner)
        ) {
            fail("Не удалось ограничить права: $path")
        }
    }

    private fun readAll(channel: SeekableByteChannel): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteBuffer.allocate(READ_BUFFER_BYTES)
        while (true) {
            buffer.clear()
            val read = channel.read(buffer)
            if (read < 0) break
            if (read > 0) out.write(buffer.array(), 0, read)
        }
        return out.toByteArray()
    }

    private fun fail(message: String): Nothing = error(message)
}
