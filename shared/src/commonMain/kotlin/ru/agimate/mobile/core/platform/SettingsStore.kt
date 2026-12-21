package ru.agimate.mobile.core.platform

/**
 * Хранилище «ключ — значение» по именованным файлам, как SharedPreferences на Android.
 *
 * Имена файлов и ключей — часть формата хранения, их задают потребители и менять их нельзя:
 * `agimate.auth`/`payload` (алиас ключа `agimate.tokens.v1`), `agimate.drafts`/`drafts` (алиас
 * `agimate.drafts.key`), `push`/`session`, `tokens`, `confirmed_at`, `revoked_tokens`, `revoked_at`,
 * `agimate.origin`/`origin`, `provider_linking`/`provider`, `started_at`,
 * `agimate.onboarding`/`seen_version`, `ui`/`theme`, `agimate.language`/`language`. Смена имени на
 * любой платформе означает потерю данных после обновления.
 *
 * `sync = true` — запись обязана лечь на диск до возврата: так пишутся токены, черновики и то, без
 * чего следующий запуск принял бы неверное решение.
 *
 * Временная Android-реализация — `PrefsSettingsStore` (SharedPreferences).
 */
interface SettingsStore {
    fun getString(file: String, key: String): String?
    fun putString(file: String, key: String, value: String, sync: Boolean = false)
    fun getInt(file: String, key: String, default: Int = 0): Int
    fun putInt(file: String, key: String, value: Int, sync: Boolean = false)
    fun getLong(file: String, key: String, default: Long = 0L): Long
    fun putLong(file: String, key: String, value: Long, sync: Boolean = false)
    fun getBoolean(file: String, key: String, default: Boolean = false): Boolean
    fun putBoolean(file: String, key: String, value: Boolean, sync: Boolean = false)
    fun remove(file: String, key: String, sync: Boolean = false)
    fun clear(file: String, sync: Boolean = false)
}
