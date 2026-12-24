import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJvmToolOperationTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/**
 * Распаковка нативного бандла JCEF из jar-артефакта `me.friwi:jcef-natives-*` в единый
 * `installDir` для установщика. Объект, а не top-level функция: вызов из `doLast` не захватывает
 * скрипт целиком и не ломает configuration cache.
 */
object CefBundleExtractor {
    private const val BLOCK = 512

    fun extract(jarFile: File, outDir: File, expectedTag: String, expectedPlatform: String) {
        outDir.deleteRecursively()
        check(outDir.mkdirs()) { "Не удалось создать каталог бандла JCEF: $outDir" }
        ZipFile(jarFile).use { zip ->
            val entry = zip.entries().asSequence().firstOrNull { it.name.endsWith(".tar.gz") }
                ?: error("В ${jarFile.name} нет .tar.gz с нативным бандлом JCEF")
            zip.getInputStream(entry).use { raw ->
                GZIPInputStream(raw).use { gz -> extractTar(gz, outDir) }
            }
        }
        val meta = File(outDir, "build_meta.json")
        check(meta.isFile) { "В бандле JCEF нет build_meta.json: $outDir" }
        val metaText = meta.readText()
        check(metaText.contains("\"release_tag\": \"$expectedTag\"")) {
            "build_meta.json не совпадает с jcefNativesTag=$expectedTag: $metaText"
        }
        check(metaText.contains("\"platform\": \"$expectedPlatform\"")) {
            "build_meta.json не совпадает с платформой $expectedPlatform: $metaText"
        }
        val lock = File(outDir, "install.lock")
        check(lock.createNewFile()) { "Не удалось создать install.lock: $lock" }
    }

    private fun extractTar(input: InputStream, outDir: File) {
        val header = ByteArray(BLOCK)
        val root = outDir.canonicalPath + File.separator
        while (readBlock(input, header)) {
            if (header.all { it.toInt() == 0 }) break
            val name = readString(header, 0, 100)
            val prefix = readString(header, 345, 155)
            val fullName = if (prefix.isEmpty()) name else "$prefix/$name"
            val mode = readOctal(header, 100, 8)
            val size = readOctal(header, 124, 12)
            val type = header[156].toInt().toChar()
            val target = File(outDir, fullName)
            require(target.canonicalPath.startsWith(root)) { "Небезопасный путь в архиве JCEF: $fullName" }
            if (type == '5') {
                target.mkdirs()
                skipFully(input, size)
            } else if (type == '0' || type == '\u0000') {
                target.parentFile?.mkdirs()
                target.outputStream().use { out -> copyFully(input, out, size) }
                if (mode and 0b001_001_001L != 0L) target.setExecutable(true, false)
            } else {
                skipFully(input, size)
            }
            skipFully(input, (BLOCK - (size % BLOCK)) % BLOCK)
        }
    }

    /**
     * jpackage-копия ресурсов приложения (AbstractJPackageTask) теряет биты исполнения: `File.copyTo`
     * создаёт файлы с правами по умолчанию. Helper'ы CEF на Unix без `+x` не запускаются (Chromium
     * возвращает launch failed), поэтому права зеркалируем из распакованного бандла в app image.
     */
    fun restoreExecutableBits(sourceCef: File, appImageRoot: File) {
        if (!sourceCef.isDirectory) return
        val targets = appImageRoot.walkTopDown()
            .filter { it.isDirectory && it.name == "cef" && it.parentFile?.name == "resources" }
            .toList()
        for (target in targets) {
            sourceCef.walkTopDown().forEach { src ->
                val dst = File(target, src.relativeTo(sourceCef).path)
                if (src.isFile && dst.isFile && src.canExecute()) {
                    dst.setExecutable(true, false)
                }
            }
        }
    }

    private fun readBlock(input: InputStream, buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) return offset > 0 && error("Обрыв заголовка tar в бандле JCEF")
            offset += read
        }
        return true
    }

    private fun readString(header: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && header[end].toInt() != 0) end++
        return String(header, offset, end - offset, Charsets.UTF_8)
    }

    private fun readOctal(header: ByteArray, offset: Int, length: Int): Long {
        var value = 0L
        for (i in offset until offset + length) {
            val c = header[i].toInt() and 0xff
            if (c == 0 || c == ' '.code) continue
            if (c < '0'.code || c > '7'.code) break
            value = value * 8 + (c - '0'.code)
        }
        return value
    }

    private fun copyFully(input: InputStream, out: java.io.OutputStream, size: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = size
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) error("Обрыв данных tar в бандле JCEF")
            out.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun skipFully(input: InputStream, size: Long) {
        var remaining = size
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) error("Обрыв данных tar в бандле JCEF")
            remaining -= read
        }
    }
}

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

val buildOs = System.getProperty("os.name").lowercase()
val buildArch = System.getProperty("os.arch").lowercase()

// Нативный бандл JCEF выбирается по ОС/архитектуре сборки. Идентификатор платформы совпадает
// с тем, что пишет jcefmaven в build_meta.json и что ждёт EnumPlatform.
val jcefNativesTag = libs.versions.jcefNativesTag.get()
val jcefPlatform: String = when {
    buildOs.contains("mac") || buildOs.contains("darwin") -> when (buildArch) {
        "aarch64", "arm64" -> "macosx-arm64"
        "amd64", "x86_64" -> "macosx-amd64"
        else -> null
    }
    buildOs.contains("win") -> if (buildArch == "amd64" || buildArch == "x86_64") "windows-amd64" else null
    buildOs.contains("linux") -> if (buildArch == "amd64" || buildArch == "x86_64") "linux-amd64" else null
    else -> null
} ?: throw GradleException(
    "JCEF: нет нативного бандла для ОС/архитектуры «$buildOs/$buildArch». " +
        "Поддержаны macOS arm64/x64, Windows x64 и Linux x64.",
)

// Открытые пакеты для JCEF/JOGL: AWT и OSR-рендер читают внутренние классы JDK через reflection.
// Набор платформенный, потому что AWT берёт peer'ы из пакета своей ОС; неверный пакет не ломает
// запуск, но оставленный без него peer недоступен. Список один для run и упакованного приложения.
val jcefJvmArgs = buildList {
    add("--add-opens")
    add("java.desktop/sun.awt=ALL-UNNAMED")
    add("--add-opens")
    add("java.desktop/java.awt.peer=ALL-UNNAMED")
    // OSR: CefBrowserOsr и JOGL читают reflect-доступом внутренности java.desktop и java.lang.
    add("--add-exports")
    add("java.base/java.lang=ALL-UNNAMED")
    add("--add-exports")
    add("java.desktop/sun.awt=ALL-UNNAMED")
    add("--add-exports")
    add("java.desktop/sun.java2d=ALL-UNNAMED")
    when {
        buildOs.contains("mac") || buildOs.contains("darwin") -> {
            add("--add-opens")
            add("java.desktop/sun.lwawt=ALL-UNNAMED")
            add("--add-opens")
            add("java.desktop/sun.lwawt.macosx=ALL-UNNAMED")
        }
        buildOs.contains("win") -> {
            add("--add-opens")
            add("java.desktop/sun.awt.windows=ALL-UNNAMED")
            add("--add-exports")
            add("java.desktop/sun.awt.windows=ALL-UNNAMED")
        }
        buildOs.contains("linux") -> {
            add("--add-opens")
            add("java.desktop/sun.awt.X11=ALL-UNNAMED")
            add("--add-exports")
            add("java.desktop/sun.awt.X11=ALL-UNNAMED")
        }
    }
}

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

val cefNativesConfiguration = configurations.create("cefNatives") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
dependencies {
    cefNativesConfiguration("me.friwi:jcef-natives-$jcefPlatform:$jcefNativesTag")
}

// Нативный jar JCEF нужен только задаче распаковки: в рантайме CEF читается из распакованного
// бандла в ресурсах приложения (`setSkipInstallation(true)`), поэтому в установщик jar не кладём —
// иначе ~140 МБ дублируются в app image рядом с распакованным бандлом.
configurations.named("runtimeClasspath") {
    exclude(group = "me.friwi", module = "jcef-natives-$jcefPlatform")
}

val cefAppResourcesDir = layout.buildDirectory.dir("cefAppResources")
val cefNativeJar: Provider<File> = cefNativesConfiguration.elements.map { elements ->
    val files = elements.map { it.asFile }
    check(files.size == 1) { "Ожидался один jar нативного бандла JCEF, а пришло: $files" }
    files.single()
}

val extractCefBundle by tasks.registering {
    group = "build"
    description = "Распаковывает нативный бандл JCEF в ресурсы desktop-приложения"
    val outRoot = cefAppResourcesDir
    val jar = cefNativeJar
    val tag = jcefNativesTag
    val platform = jcefPlatform
    inputs.file(jar)
    inputs.property("tag", tag)
    inputs.property("platform", platform)
    outputs.dir(outRoot.map { it.dir("common/cef") })
    doLast {
        val outDir = outRoot.get().asFile.resolve("common/cef")
        CefBundleExtractor.extract(jar.get(), outDir, tag, platform)
    }
}

// Лицензии CEF/Chromium/JOGL/GlueGen и jcefmaven лежат в поставке рядом с бандлом
// (`$APPDIR/resources/licenses`); «О программе» в приложении нет, поэтому файлы доступны
// напрямую в ресурсах установленного приложения.
val syncAppLicenses by tasks.registering(Sync::class) {
    group = "build"
    description = "Кладёт тексты лицензий сторонних компонентов в ресурсы desktop-приложения"
    from(layout.projectDirectory.dir("licenses")) {
        include("*.txt")
    }
    into(cefAppResourcesDir.map { it.dir("common/licenses") })
}

tasks.matching { it.name == "prepareAppResources" || it.name == "prepareReleaseAppResources" }.configureEach {
    dependsOn(extractCefBundle, syncAppLicenses)
}

// JDK 25 jpackage для DEB сам вычисляет Depends из ELF-зависимостей образа приложения
// (ldd + dpkg -S), включая libcef.so и helper'ы из resources/cef. Chromium часть библиотек
// (NSS, GBM, звук, шрифты) загружает через dlopen, и они могут не попасть в DT_NEEDED;
// дополнительные пакеты можно дописать свойством `-PagimateDebExtraDepends="pkg1, pkg2"` —
// jpackage JDK 25 принимает их через `--linux-package-deps <pkg1,pkg2>`: опция и значение идут
// двумя аргументами, а значение без пробелов (`Arguments.toCLIOption` не разбирает `=`, а
// `CommandLine.Tokenizer` режет неэкранированные пробелы).
val extraDebDepends = (providers.gradleProperty("agimateDebExtraDepends").orNull ?: "")
    .split(',')
    .map { it.trim() }
    .filter { it.isNotEmpty() }
if (extraDebDepends.isNotEmpty()) {
    val deps = extraDebDepends.joinToString(",")
    tasks.matching { it.name == "packageDeb" }.configureEach {
        (this as AbstractJvmToolOperationTask).freeArgs.apply {
            add("--linux-package-deps")
            add(deps)
        }
    }
}

// jpackage-копия app image теряет биты исполнения helper'ов CEF (см. restoreExecutableBits).
tasks.matching { it.name == "createDistributableImpl" || it.name == "createReleaseDistributableImpl" }
    .configureEach {
        val sourceCef = cefAppResourcesDir.map { it.dir("common/cef") }
        val imageRoot = outputs.files
        doLast {
            CefBundleExtractor.restoreExecutableBits(sourceCef.get().asFile, imageRoot.singleFile)
        }
    }

compose.desktop {
    application {
        mainClass = "ru.agimate.mobile.desktop.MainKt"
        // jpackage есть только у полного JDK 25. Если Gradle-демон запущен на образе без него
        // (например, JBR Android Studio), путь к JDK 25 передаётся свойством
        // `-PagimateJdkHome=/path/to/jdk-25`; по умолчанию используется java.home демона.
        providers.gradleProperty("agimateJdkHome").orNull?.let { javaHome = it }
        // JDK 25 предупреждает о restricted/terminally deprecated методах:
        // Skiko грузит нативную библиотеку через System.load, а protobuf-javalite из
        // centrifuge-java зовёт sun.misc.Unsafe::arrayBaseOffset. Флаги глушат шум;
        // убрать второй можно, когда protobuf перестанет ходить в Unsafe.
        jvmArgs += listOf(
            "--enable-native-access=ALL-UNNAMED",
            "--sun-misc-unsafe-memory-access=allow",
        )
        jvmArgs += jcefJvmArgs
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            // Распакованный бандл JCEF попадает в ресурсы приложения ($APPDIR/resources/cef).
            appResourcesRootDir.set(cefAppResourcesDir)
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
