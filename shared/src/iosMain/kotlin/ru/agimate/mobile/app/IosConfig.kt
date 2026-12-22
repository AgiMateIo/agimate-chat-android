package ru.agimate.mobile.app

import ru.agimate.mobile.core.platform.AppConfig

/**
 * Конфигурация iOS-сборки.
 *
 * Версию и dev-флаг задаёт сгенерированный Gradle `IosBuildInfo`: prod-конфиг по умолчанию,
 * `AGIMATE_DEV=1` или `-PagimateDev=true` переключает на локальные адреса. Пуши на iOS v1 не
 * подняты, поэтому `rustoreProjectId` пуст, а App Link не используется — возврат входа идёт по
 * схеме `agimate://auth`.
 */
fun iosAppConfig(dev: Boolean, versionName: String): AppConfig = if (dev) {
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
        allowOriginOverride = false,
        useAppLink = false,
        rustoreProjectId = "",
        appVersionName = versionName,
    )
}
