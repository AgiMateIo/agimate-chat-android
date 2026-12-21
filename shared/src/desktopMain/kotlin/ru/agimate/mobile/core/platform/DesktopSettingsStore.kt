package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Properties

/**
 * Временная desktop-реализация фазы 4: [SettingsStore] на properties-файлах в `~/.agimate/`.
 *
 * Имена файлов и ключей — те же, что в контракте: `agimate.auth`/`payload`,
 * `agimate.language`/`language`, `ui`/`theme`, `push`/`session` и остальные. Значения пишутся на
 * диск сразу: `sync = true` здесь ничего не меняет — файл и так ложится до возврата.
 *
 * Фаза 5 заменит это на каталог данных ОС и права `0600`; сейчас каталог в домашнем профиле
 * пользователя — временное место, чтобы пережить перезапуск desktop-приложения.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopSettingsStore @Inject constructor() : SettingsStore {

    private val lock = SynchronizedObject()
    private val root: File = File(System.getProperty("user.home"), ".agimate")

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

    private fun loaded(file: String): Properties {
        val properties = Properties()
        val target = fileFor(file)
        if (target.isFile) {
            runCatching {
                FileInputStream(target).use { input ->
                    properties.load(input.reader(Charsets.UTF_8))
                }
            }
        }
        return properties
    }

    private fun store(file: String, properties: Properties) {
        if (!root.isDirectory && !root.mkdirs()) {
            error("Не удалось создать каталог настроек: $root")
        }
        FileOutputStream(fileFor(file)).use { output ->
            properties.store(output.writer(Charsets.UTF_8), null)
        }
    }

    private fun fileFor(file: String): File = File(root, file)
}
