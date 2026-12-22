pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // SDK пуш-уведомлений RuStore в Maven Central не публикуется — только сюда.
        maven("https://nexus-external.rustore.ru/repository/maven-rustore-exposed") {
            content { includeGroupByRegex("ru\\.rustore.*") }
        }
    }
}

rootProject.name = "AgiMate"

// Версия одна на Android и desktop, поэтому проверяется здесь один раз и до настройки проектов:
// битое значение должно падать с понятной причиной, а не расходиться между шеллами.
// major/minor ≤ 255 — потолок Windows MSI в validatePackageVersions() Compose Desktop;
// patch ≤ 999 — разрядность формулы versionCode Android (major * 1_000_000 + minor * 1_000 + patch).
val agimateVersion = providers.gradleProperty("agimateVersion").orNull
    ?: throw IllegalStateException(
        "agimateVersion не задана в gradle.properties: без неё не вывести версию Android и desktop-пакета",
    )
val agimateVersionParts = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    .matchEntire(agimateVersion)
    ?.groupValues
    ?.drop(1)
    ?.map(String::toInt)
    ?: throw IllegalStateException(
        "agimateVersion «$agimateVersion» не в формате semver M.m.p (три числа через точку, каждое до трёх цифр)",
    )
check(agimateVersionParts[0] <= 255 && agimateVersionParts[1] <= 255) {
    "agimateVersion «$agimateVersion»: major и minor должны быть не больше 255 — " +
        "это ограничение Windows MSI в validatePackageVersions() Compose Desktop"
}
check(agimateVersionParts[2] <= 999) {
    "agimateVersion «$agimateVersion»: patch должен быть не больше 999 — " +
        "это разрядность формулы versionCode Android (major * 1_000_000 + minor * 1_000 + patch)"
}

include(":androidApp")
include(":shared")
include(":desktopApp")
