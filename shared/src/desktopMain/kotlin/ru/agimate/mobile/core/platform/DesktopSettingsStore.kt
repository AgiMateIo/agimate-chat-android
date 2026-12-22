package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import java.io.ByteArrayInputStream
import java.nio.file.Path
import java.nio.file.attribute.UserPrincipal
import java.util.Properties

/**
 * Desktop-реализация [SettingsStore] на properties-файлах в каталоге данных ОС ([DesktopPaths]).
 *
 * Имена файлов и ключей — те же, что в контракте: `agimate.auth`/`payload`,
 * `agimate.language`/`language`, `ui`/`theme`, `push`/`session` и остальные. Имя файла обязано
 * быть простым именем без путей и `..`. Каталог данных создаётся с правами `0700`, файлы — с
 * `0600` (на Windows — DACL только владельцу), запись атомарная: временный `.part` в том же
 * каталоге переносится на цель после успешной записи. Любая ошибка безопасности — исключение,
 * тихих пустых чтений и обходных путей нет. Значения пишутся на диск сразу: `sync = true` здесь
 * ничего не меняет — файл и так ложится до возврата.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopSettingsStore @Inject constructor(
    private val paths: DesktopPaths,
) : SettingsStore {

    private val lock = SynchronizedObject()

    /**
     * Владелец, которому должен принадлежать каталог настроек: владелец домашнего каталога.
     * `null` закрывает доступ к хранилищу (fail-closed).
     */
    private val expectedOwner: UserPrincipal? by lazy { DesktopFileSecurity.homeOwner() }

    override fun getString(file: String, key: String): String? = synchronized(lock) {
        loaded(file).getProperty(key)
    }

    override fun putString(file: String, key: String, value: String, sync: Boolean) {
        update(file) { it.setProperty(key, value) }
    }

    override fun getInt(file: String, key: String, default: Int): Int = synchronized(lock) {
        loaded(file).getProperty(key)?.toIntOrNull() ?: default
    }

    override fun putInt(file: String, key: String, value: Int, sync: Boolean) {
        putString(file, key, value.toString(), sync)
    }

    override fun getLong(file: String, key: String, default: Long): Long = synchronized(lock) {
        loaded(file).getProperty(key)?.toLongOrNull() ?: default
    }

    override fun putLong(file: String, key: String, value: Long, sync: Boolean) {
        putString(file, key, value.toString(), sync)
    }

    override fun getBoolean(file: String, key: String, default: Boolean): Boolean = synchronized(lock) {
        loaded(file).getProperty(key)?.toBooleanStrictOrNull() ?: default
    }

    override fun putBoolean(file: String, key: String, value: Boolean, sync: Boolean) {
        putString(file, key, value.toString(), sync)
    }

    override fun remove(file: String, key: String, sync: Boolean) {
        update(file) { it.remove(key) }
    }

    override fun clear(file: String, sync: Boolean) {
        update(file) { it.clear() }
    }

    private fun update(file: String, change: (Properties) -> Unit) = synchronized(lock) {
        val properties = loaded(file)
        change(properties)
        store(file, properties)
    }

    /**
     * Отсутствующий файл настроек — пустой набор свойств без создания каталога (первый запуск на
     * чистом профиле). Существующий читается через [DesktopFileSecurity.readPrivateFile]: каталог
     * данных проверяется, файл открывается с `NOFOLLOW_LINKS`. Ошибки безопасности не глотаются.
     */
    private fun loaded(file: String): Properties {
        val properties = Properties()
        val target = fileFor(file)
        val bytes = DesktopFileSecurity.readPrivateFile(
            target,
            expectedOwner,
            privateDirs = listOf(paths.dataDir),
        )
        if (bytes != null) {
            properties.load(ByteArrayInputStream(bytes).reader(Charsets.UTF_8))
        }
        return properties
    }

    private fun store(file: String, properties: Properties) {
        val target = fileFor(file)
        DesktopFileSecurity.writePrivateAtomically(target, expectedOwner) { output ->
            val writer = output.writer(Charsets.UTF_8)
            properties.store(writer, null)
            writer.flush()
        }
    }

    /** Простое имя файла в каталоге данных: без путей, `..` и посторонних символов. */
    private fun fileFor(file: String): Path {
        if (file.isEmpty() || "." == file || ".." == file || ".." in file ||
            !SIMPLE_NAME.matches(file)
        ) {
            error("Недопустимое имя файла настроек: $file")
        }
        return paths.dataDir.resolve(file)
    }

    private companion object {
        val SIMPLE_NAME = Regex("[A-Za-z0-9._-]+")
    }
}
