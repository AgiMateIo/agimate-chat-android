import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.metro)
}

// Dev-конфиг выбирается на этапе конфигурации и зашивается в генерируемый IosBuildInfo: в рантайме
// переменная не читается, а configuration cache сам инвалидируется при смене AGIMATE_DEV или
// -PagimateDev. Прод-конфиг — по умолчанию.
val iosDevFlag = (providers.environmentVariable("AGIMATE_DEV").orNull == "1") ||
    (providers.gradleProperty("agimateDev").orNull == "true")
val generatedIosBuildInfoDir = layout.buildDirectory.dir("generated/iosBuildInfo/kotlin")

val generateIosBuildInfo by tasks.registering {
    group = "build"
    description = "Генерирует IosBuildInfo с версией и dev-флагом для iOS-приложения"
    // Значения захвачены локально до doLast: обращение к project/layout/providers внутри doLast
    // ломает configuration cache, а inputs.property заставляет перегенерировать файл при смене флага.
    val outputDir = generatedIosBuildInfoDir.get().asFile
    val versionName = providers.gradleProperty("agimateVersion").get()
    val dev = iosDevFlag
    inputs.property("versionName", versionName)
    inputs.property("dev", dev)
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.resolve("ru/agimate/mobile/app/IosBuildInfo.kt")
        file.parentFile.mkdirs()
        file.writeText(
            """
            |// Сгенерировано задачей generateIosBuildInfo — не править руками.
            |package ru.agimate.mobile.app
            |
            |internal object IosBuildInfo {
            |    const val VERSION_NAME: String = "$versionName"
            |    const val DEV: Boolean = $dev
            |}
            |
            """.trimMargin(),
        )
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    android {
        namespace = "ru.agimate.mobile.shared"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
        androidResources { enable = true }
        withHostTest {
            isReturnDefaultValues = true
            // R-класс нужен хост-тестам в рантайме: без merged resources его нет на test runtime classpath.
            isIncludeAndroidResources = true
        }
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    // Без явного jvmTarget desktop наследует JDK демона (gradle-daemon-jvm.properties, 25) и
    // выпускает class-файлы major 69, которые не читает ни один JVM 17-рантайм.
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    iosArm64()
    iosSimulatorArm64()
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            // Статический framework: Xcode линкует его напрямую, без встраивания dynamic-бинаря
            // и отдельной подписи; ресурсы Compose собираются плагином и кладутся рядом.
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.animation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.components.resources)
            implementation(libs.lifecycle.runtime.compose.kmp)
            implementation(libs.lifecycle.viewmodel.compose.kmp)
            implementation(libs.lifecycle.viewmodel.savedstate.kmp)
            implementation(libs.navigation.compose.kmp)
            implementation(libs.navigationevent.compose)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.okio)
            implementation(libs.kotlinx.io.core)
            implementation(libs.ktor.client.core)
            implementation(libs.kotlinx.atomicfu)
            implementation(libs.metro.runtime)
            implementation(libs.metro.viewmodel.compose)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
            implementation(libs.markdown.renderer)
            implementation(libs.markdown.renderer.m3)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.lifecycle.runtime.ktx)
            implementation(libs.androidx.browser)
            implementation(libs.androidx.webkit)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.centrifuge)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.rustore.universalpush)
            implementation(libs.rustore.universalrustore)
            implementation(libs.rustore.universalfcm)
            // Пин транзитивного WorkManager из пуш-SDK — почему, рассказано у версии в каталоге.
            implementation(libs.androidx.work.runtime)
        }
        // Kotlin не поддерживает общий source set JVM+Android; один каталог исходников
        // подключается к обеим целям как srcDir и компилируется дважды.
        val jvmShared = layout.projectDirectory.dir("src/jvmShared/kotlin")
        getByName("androidMain").kotlin.srcDir(jvmShared)
        getByName("desktopMain") {
            kotlin.srcDir(jvmShared)
            dependencies {
                implementation(libs.centrifuge)
                implementation(libs.ktor.client.okhttp)
                implementation(libs.kotlinx.coroutines.swing)
            }
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        getByName("iosMain").kotlin.srcDir(generatedIosBuildInfoDir)
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.kotlinx.coroutines.test)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

compose.resources {
    packageOfResClass = "ru.agimate.mobile.shared.generated.resources"
}

tasks.matching { it.name.startsWith("compileKotlinIos") }.configureEach {
    dependsOn(generateIosBuildInfo)
}

/**
 * Запрещает платформенные импорты и скрытые JVM/Android-вызовы в commonMain.
 *
 * `coil3.*` разрешён: Coil 3 — мультиплатформенная библиотека (`coil-compose`,
 * `coil-network-ktor3`). `synchronized(lock)` не запрещается строкой: в commonMain это
 * `kotlinx.atomicfu`, а не JVM-примитив.
 */
val verifyCommonPurity by tasks.registering {
    group = "verification"
    description = "Запрещает платформенные импорты и вызовы в commonMain"
    val commonDir = layout.projectDirectory.dir("src/commonMain/kotlin").asFile
    doLast {
        // Заменяет комментарии и содержимое строковых/символьных литералов пробелами,
        // сохраняя переводы строк: скан не ловит упоминания в KDoc и строках («вместо
        // LocalConfiguration», val msg = "LocalContext"). Выражения ${...} в шаблонах строк
        // остаются кодом. Замена идёт пробелами, а не удалением, чтобы `Local/*x*/Context`
        // не склеился в `LocalContext`; вложенные блочные комментарии (`/* /* */ */`)
        // учитываются счётчиком глубины.
        fun scanCode(source: String): String {
            val out = StringBuilder(source.length)
            fun blank(c: Char) {
                out.append(if (c == '\n') '\n' else ' ')
            }
            // Режимы: 0 — код, 1 — обычная строка, 2 — raw-строка, 3 — символьный литерал.
            var mode = 0
            var inLineComment = false
            var blockDepth = 0
            // Шаблон `${...}`: стек вида внешней строки и глубина фигурных скобок в выражении.
            val templateKinds = mutableListOf<Int>()
            val templateBraces = mutableListOf<Int>()
            var i = 0
            while (i < source.length) {
                val c = source[i]
                val next = source.getOrNull(i + 1)
                if (inLineComment) {
                    if (c == '\n') {
                        inLineComment = false
                        out.append(c)
                    } else {
                        blank(c)
                    }
                    i++
                    continue
                }
                if (blockDepth > 0) {
                    when {
                        c == '/' && next == '*' -> {
                            blank(c); blank('*'); blockDepth++; i += 2
                        }
                        c == '*' && next == '/' -> {
                            blank(c); blank('/'); blockDepth--; i += 2
                        }
                        else -> {
                            blank(c); i++
                        }
                    }
                    continue
                }
                when (mode) {
                    1 -> when {
                        c == '\\' -> {
                            blank(c); i++
                            if (i < source.length) { blank(source[i]); i++ }
                        }
                        c == '"' -> {
                            blank(c); mode = 0; i++
                        }
                        c == '$' && next == '{' -> {
                            blank(c); blank('{'); i += 2
                            templateKinds.add(1); templateBraces.add(0); mode = 0
                        }
                        else -> {
                            blank(c); i++
                        }
                    }
                    2 -> when {
                        c == '"' && next == '"' && source.getOrNull(i + 2) == '"' -> {
                            blank(c); blank('"'); blank('"'); mode = 0; i += 3
                        }
                        c == '$' && next == '{' -> {
                            blank(c); blank('{'); i += 2
                            templateKinds.add(2); templateBraces.add(0); mode = 0
                        }
                        else -> {
                            blank(c); i++
                        }
                    }
                    3 -> when {
                        c == '\\' -> {
                            blank(c); i++
                            if (i < source.length) { blank(source[i]); i++ }
                        }
                        c == '\'' -> {
                            blank(c); mode = 0; i++
                        }
                        else -> {
                            blank(c); i++
                        }
                    }
                    else -> when {
                        c == '/' && next == '/' -> {
                            blank(c); blank('/'); inLineComment = true; i += 2
                        }
                        c == '/' && next == '*' -> {
                            blank(c); blank('*'); blockDepth = 1; i += 2
                        }
                        c == '"' && next == '"' && source.getOrNull(i + 2) == '"' -> {
                            blank(c); blank('"'); blank('"'); mode = 2; i += 3
                        }
                        c == '"' -> {
                            blank(c); mode = 1; i++
                        }
                        c == '\'' -> {
                            blank(c); mode = 3; i++
                        }
                        c == '{' -> {
                            if (templateBraces.isNotEmpty()) {
                                templateBraces[templateBraces.lastIndex]++
                            }
                            out.append(c); i++
                        }
                        c == '}' -> {
                            if (templateBraces.isNotEmpty()) {
                                val depth = templateBraces.last()
                                if (depth == 0) {
                                    blank(c)
                                    templateBraces.removeAt(templateBraces.lastIndex)
                                    mode = templateKinds.removeAt(templateKinds.lastIndex)
                                } else {
                                    templateBraces[templateBraces.lastIndex] = depth - 1
                                    out.append(c)
                                }
                            } else {
                                out.append(c)
                            }
                            i++
                        }
                        else -> {
                            out.append(c); i++
                        }
                    }
                }
            }
            return out.toString()
        }
        val forbiddenImports = Regex(
            """^import\s+(android\.|androidx\.activity\.|androidx\.browser\.|androidx\.webkit\.|androidx\.compose\.material\.icons\.|java\.|javax\.|okhttp3\.|retrofit2\.|io\.github\.centrifugal\.|ru\.rustore\.|com\.google\.|org\.json\.|ru\.agimate\.mobile(\.shared)?\.(R|BuildConfig))""",
            RegexOption.MULTILINE,
        )
        val forbiddenCalls = listOf(
            "LocalContext",
            "LocalConfiguration",
            "LocalActivity",
            "androidx.activity.compose.BackHandler",
            "String.format(",
        )
        // Регулярки ловят вызовы без импорта: полностью квалифицированные `android.*`, `java.*`,
        // `javax.*` (но не `androidx.*`: после `android` обязан идти точка) и любые пробелы перед
        // скобкой у `System.currentTimeMillis`.
        val forbiddenCallPatterns = listOf(
            Regex("""System\.currentTimeMillis\s*\("""),
            Regex("""\b(?:android|java|javax)\.[a-z]"""),
        )
        val violations = commonDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                val relative = file.relativeTo(commonDir)
                val source = scanCode(file.readText())
                val imports = forbiddenImports.findAll(source).map { match ->
                    val line = source.take(match.range.first).count { it == '\n' } + 1
                    "$relative:$line: ${match.value.lineSequence().first()}"
                }
                val calls = source.lines().withIndex().flatMap { (index, line) ->
                    val plain = forbiddenCalls.filter { line.contains(it) }.map { token ->
                        "$relative:${index + 1}: $token"
                    }
                    val patterns = if (line.trimStart().startsWith("import ")) {
                        emptyList()
                    } else {
                        forbiddenCallPatterns.filter { it.containsMatchIn(line) }.map { regex ->
                            "$relative:${index + 1}: ${regex.pattern}"
                        }
                    }
                    plain + patterns
                }
                imports + calls
            }
            .toList()
        if (violations.isNotEmpty()) {
            throw GradleException(
                "commonMain содержит запрещённые платформенные импорты или вызовы:\n" +
                    violations.joinToString("\n"),
            )
        }
    }
}
