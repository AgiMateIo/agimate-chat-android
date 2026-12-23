package ru.agimate.mobile.app

import ru.agimate.mobile.core.platform.AppConfig

/**
 * Конфигурация desktop-приложения из сборочных флагов.
 *
 * По умолчанию (`dev = false`) — продакшн: отладка выключена, запросы идут на боевые backend и
 * сайт, а адрес сервера можно сменить в настройках (`allowOriginOverride = true`): self-hosted
 * установка — штатный сценарий, а `http://` там разрешён с предупреждением в интерфейсе.
 * Dev-конфигурация (`http://localhost:8000` и `http://localhost:3000`, `debug = true`) включается
 * явной сборочной опцией для локального бэкенда/сайта: `AGIMATE_DEV=1` или
 * `-PagimateDev=true`. Флаг читает Gradle на этапе конфигурации и кладёт в генерируемый
 * `BuildInfo.DEV`, поэтому в рантайме переменная окружения не читается.
 */
fun desktopAppConfig(dev: Boolean, versionName: String): AppConfig = if (dev) {
    AppConfig(
        debug = true,
        apiOrigin = "http://localhost:8000",
        siteOrigin = "http://localhost:3000",
        allowOriginOverride = true,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = versionName,
    )
} else {
    AppConfig(
        debug = false,
        apiOrigin = "https://api.agimate.io",
        siteOrigin = "https://www.agimate.io",
        allowOriginOverride = true,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = versionName,
    )
}
