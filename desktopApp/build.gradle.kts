import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    // Плагин application намеренно не подключён: Compose Desktop сам регистрирует run, дубль ломает запуск.
}

// Версия — из единственного источника в gradle.properties; формат и границы проверены в
// settings.gradle.kts до настройки проектов, поэтому повторной валидации здесь нет.
val agimateVersion = providers.gradleProperty("agimateVersion").get()

// jpackage на macOS отклоняет --app-version с первым числом 0 («The first number in an
// app-version cannot be zero or negative»), а версия приложения до 1.0.0 остаётся 0.x — для
// DMG/образа macOS подставляем валидную 1.0.0. При версии >= 1.0.0 значения совпадают, поэтому
// расхождение CFBundle-версии с версией приложения существует только до 1.0.0.
val macOSPackageVersion = if (agimateVersion.startsWith("0.")) "1.0.0" else agimateVersion

// Dev-конфиг выбирается на этапе конфигурации и зашивается в генерируемый BuildInfo: в рантайме
// переменная не читается, а configuration cache сам инвалидируется при смене AGIMATE_DEV или
// -PagimateDev. Прод-конфиг — по умолчанию.
val devFlag = (providers.environmentVariable("AGIMATE_DEV").orNull == "1") ||
    (providers.gradleProperty("agimateDev").orNull == "true")

val generatedBuildInfoDir = layout.buildDirectory.dir("generated/buildInfo/kotlin")

val generateDesktopBuildInfo by tasks.registering {
    group = "build"
    description = "Генерирует BuildInfo с версией и dev-флагом для desktop-приложения"
    // Значения захвачены локально до doLast: обращение к project/layout/providers внутри doLast
    // ломает configuration cache, а inputs.property заставляет перегенерировать файл при смене флага.
    val outputDir = generatedBuildInfoDir.get().asFile
    val versionName = agimateVersion
    val dev = devFlag
    inputs.property("versionName", versionName)
    inputs.property("dev", dev)
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.resolve("ru/agimate/mobile/desktop/BuildInfo.kt")
        file.parentFile.mkdirs()
        file.writeText(
            """
            |// Сгенерировано задачей generateDesktopBuildInfo — не править руками.
            |package ru.agimate.mobile.desktop
            |
            |internal object BuildInfo {
            |    const val VERSION_NAME: String = "$versionName"
            |    const val DEV: Boolean = $dev
            |}
            |
            """.trimMargin(),
        )
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.metro.viewmodel.compose)
    implementation(libs.navigationevent.compose)
    // Ktor логирует через SLF4J, но свою реализацию не тянет.
    runtimeOnly(libs.slf4j.simple)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
    sourceSets["main"].kotlin.srcDir(generatedBuildInfoDir)
}

tasks.named("compileKotlin") {
    dependsOn(generateDesktopBuildInfo)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

compose.desktop {
    application {
        mainClass = "ru.agimate.mobile.desktop.MainKt"
        // JDK 25 предупреждает о restricted/terminally deprecated методах:
        // Skiko грузит нативную библиотеку через System.load, а protobuf-javalite из
        // centrifuge-java зовёт sun.misc.Unsafe::arrayBaseOffset. Флаги глушат шум;
        // убрать второй можно, когда protobuf перестанет ходить в Unsafe.
        jvmArgs += listOf(
            "--enable-native-access=ALL-UNNAMED",
            "--sun-misc-unsafe-memory-access=allow",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "AgiMate"
            packageVersion = agimateVersion
            description = "AgiMate chat"
            copyright = "Copyright 2026 AgiMate"
            vendor = "AgiMate"
            // Дефолтные модули Compose (java.base, java.desktop, java.logging, jdk.crypto.ec)
            // дополняются явно: TLS, prefs/naming и Unsafe для Centrifuge/окружения.
            modules(
                "java.desktop",
                "java.logging",
                "java.naming",
                "java.prefs",
                "jdk.crypto.ec",
                "jdk.unsupported",
            )
            macOS {
                packageVersion = macOSPackageVersion
                bundleID = "ru.agimate.chat"
                iconFile.set(file("icons/agimate.icns"))
            }
            windows {
                iconFile.set(file("icons/agimate.ico"))
                menuGroup = "AgiMate"
                upgradeUuid = "9d0e5c1e-6f0a-4e3b-8f38-2b6a3f4f6a77"
                shortcut = true
            }
            linux {
                // Тот же PNG лежит в стандартном src/main/resources: /agimate.png читает окно,
                // а .icns/.ico в jar не попадают.
                iconFile.set(file("src/main/resources/agimate.png"))
                packageName = "agimate"
                shortcut = true
            }
        }
    }
}
