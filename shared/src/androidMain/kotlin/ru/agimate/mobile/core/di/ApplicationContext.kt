package ru.agimate.mobile.core.di

import dev.zacsweers.metro.Qualifier

/**
 * Явная замена прежнему квалификатору контекста приложения на фазе 1 миграции: код, который брал
 * контекст приложения, помечает им точку внедрения. На фазе 2 имя уедет в `PlatformDeps` (спека §8),
 * и ссылки на этот класс переедут туда же.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationContext
