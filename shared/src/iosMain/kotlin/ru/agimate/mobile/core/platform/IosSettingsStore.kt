package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import platform.Foundation.NSUserDefaults

/**
 * iOS-реализация [SettingsStore] на `NSUserDefaults`: каждый именованный файл — отдельный suite
 * `ru.agimate.<file>`.
 *
 * Формат файлов и ключей — контракт [SettingsStore]: имена файлов и ключей задают потребители
 * (`agimate.auth`/`payload`, `agimate.language`/`language`, `agimate.drafts`/`drafts` и т. д.).
 * Отдельный suite на файл нужен, чтобы `clear(file)` удалял свой domain и не задевал соседей;
 * префикс `ru.agimate.` не совпадает с bundle id, как того требует Apple. В Kotlin/Native
 * `NSInteger` 64-битный, поэтому `integerForKey`/`setInteger` хранят и `Int`, и `Long` (отдельных
 * `setLongLong`/`longLongForKey` у `NSUserDefaults` нет).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosSettingsStore @Inject constructor() : SettingsStore {

    override fun getString(file: String, key: String): String? =
        defaults(file).stringForKey(key)

    override fun putString(file: String, key: String, value: String, sync: Boolean) {
        val defaults = defaults(file)
        defaults.setObject(value, forKey = key)
        if (sync) defaults.synchronize()
    }

    override fun getInt(file: String, key: String, default: Int): Int {
        val defaults = defaults(file)
        if (defaults.objectForKey(key) == null) return default
        return defaults.integerForKey(key).toInt()
    }

    override fun putInt(file: String, key: String, value: Int, sync: Boolean) {
        val defaults = defaults(file)
        defaults.setInteger(value.toLong(), forKey = key)
        if (sync) defaults.synchronize()
    }

    override fun getLong(file: String, key: String, default: Long): Long {
        val defaults = defaults(file)
        if (defaults.objectForKey(key) == null) return default
        return defaults.integerForKey(key)
    }

    override fun putLong(file: String, key: String, value: Long, sync: Boolean) {
        val defaults = defaults(file)
        defaults.setInteger(value, forKey = key)
        if (sync) defaults.synchronize()
    }

    override fun getBoolean(file: String, key: String, default: Boolean): Boolean {
        val defaults = defaults(file)
        if (defaults.objectForKey(key) == null) return default
        return defaults.boolForKey(key)
    }

    override fun putBoolean(file: String, key: String, value: Boolean, sync: Boolean) {
        val defaults = defaults(file)
        defaults.setBool(value, forKey = key)
        if (sync) defaults.synchronize()
    }

    override fun remove(file: String, key: String, sync: Boolean) {
        val defaults = defaults(file)
        defaults.removeObjectForKey(key)
        if (sync) defaults.synchronize()
    }

    override fun clear(file: String, sync: Boolean) {
        val defaults = defaults(file)
        defaults.removePersistentDomainForName(suiteName(file))
        if (sync) defaults.synchronize()
    }

    private fun defaults(file: String): NSUserDefaults = NSUserDefaults(suiteName = suiteName(file))

    private fun suiteName(file: String): String = "$SUITE_PREFIX$file"

    private companion object {
        const val SUITE_PREFIX = "ru.agimate."
    }
}
