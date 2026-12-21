package ru.agimate.mobile.core.platform

/**
 * Файл, уже лежащий в кэше приложения, — так его видят внешние действия.
 *
 * Непрозрачный маркер: общий код только передаёт его из хранилища файлов наружу, а то, как он
 * указывает на файл (`content://` на Android), — дело платформы. Живёт в `core.platform`, чтобы
 * [ExternalActions] не зависел от `core.files`.
 *
 * Временная Android-реализация — `AndroidCachedFile` (адрес `FileProvider`).
 */
interface CachedFile
