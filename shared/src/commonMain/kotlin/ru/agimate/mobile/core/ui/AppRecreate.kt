package ru.agimate.mobile.core.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Пересоздание корня интерфейса после смены настройки, которая применяется на старте активности.
 *
 * На Android тема подменяет конфигурацию в `attachBaseContext`, а язык до Android 13 — ещё и
 * конфигурацию контекста; обе настройки вступают в силу на следующем создании активности, поэтому
 * экран обязан попросить `Activity.recreate()`. На платформах, где пересоздавать нечего, провайдер
 * может оставить пустое действие по умолчанию.
 */
val LocalAppRecreate = staticCompositionLocalOf<() -> Unit> { {} }
