package ru.agimate.mobile.core.platform

import android.content.Context
import androidx.core.content.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.core.di.ApplicationContext

/**
 * Временная Android-реализация [SettingsStore] поверх SharedPreferences.
 *
 * Файл открывается по имени, которое передал потребитель: имена и ключи обязаны совпадать с теми,
 * что писал прежний код, иначе данные после обновления потеряются. `sync = true` — `commit()`,
 * иначе `apply()`.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class PrefsSettingsStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : SettingsStore {

    override fun getString(file: String, key: String): String? = prefs(file).getString(key, null)

    override fun putString(file: String, key: String, value: String, sync: Boolean) {
        prefs(file).edit(commit = sync) { putString(key, value) }
    }

    override fun getInt(file: String, key: String, default: Int): Int = prefs(file).getInt(key, default)

    override fun putInt(file: String, key: String, value: Int, sync: Boolean) {
        prefs(file).edit(commit = sync) { putInt(key, value) }
    }

    override fun getLong(file: String, key: String, default: Long): Long = prefs(file).getLong(key, default)

    override fun putLong(file: String, key: String, value: Long, sync: Boolean) {
        prefs(file).edit(commit = sync) { putLong(key, value) }
    }

    override fun getBoolean(file: String, key: String, default: Boolean): Boolean =
        prefs(file).getBoolean(key, default)

    override fun putBoolean(file: String, key: String, value: Boolean, sync: Boolean) {
        prefs(file).edit(commit = sync) { putBoolean(key, value) }
    }

    override fun remove(file: String, key: String, sync: Boolean) {
        prefs(file).edit(commit = sync) { remove(key) }
    }

    override fun clear(file: String, sync: Boolean) {
        prefs(file).edit(commit = sync) { clear() }
    }

    private fun prefs(file: String) = context.getSharedPreferences(file, Context.MODE_PRIVATE)
}
