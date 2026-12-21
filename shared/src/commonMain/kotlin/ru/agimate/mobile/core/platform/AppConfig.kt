package ru.agimate.mobile.core.platform

/**
 * Конфигурация сборки, которую платформа передаёт общему коду.
 * Android собирает её из сборочных констант своего флейвора; desktop/iOS — из своих.
 * Общий код сборочных файлов не видит: любая настройка сборки приходит сюда.
 */
data class AppConfig(
    val debug: Boolean,
    val apiOrigin: String,
    val siteOrigin: String,
    val allowOriginOverride: Boolean,
    val useAppLink: Boolean,
    val rustoreProjectId: String,
    val appVersionName: String,
)
