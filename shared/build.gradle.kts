import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/**
 * Представление исходника для сканов `verifyCommonPurity` и `verifyLayering`.
 *
 * Объект, а не top-level функция скрипта: вызов top-level объявления скрипта из `doLast`
 * захватывает скрипт целиком и ломает configuration cache.
 */
object CommonSourceScan {
    /**
     * Заменяет комментарии и содержимое строковых/символьных литералов пробелами,
     * сохраняя переводы строк: скан не ловит упоминания в KDoc и строках («вместо
     * LocalConfiguration», val msg = "LocalContext"). Выражения ${...} в шаблонах строк
     * остаются кодом. Замена идёт пробелами, а не удалением, чтобы `Local/*x*/Context`
     * не склеился в `LocalContext`; вложенные блочные комментарии (`/* /* */ */`)
     * учитываются счётчиком глубины.
     */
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
}

/**
 * Проверяет запрещённые направления импортов и полностью квалифицированных ссылок,
 * а также циклы между пакетами `commonMain`.
 *
 * Правила (источник → запрещённые цели):
 * - `design` → любой внутренний пакет `ru.agimate.mobile.*`;
 * - `data` → `feature.*`, `app.*`, `navigation.*`, `design`, а также `core.*`, кроме
 *   `core.network`, `core.platform`, `core.ui.text`, `core.di`, `core.views`;
 * - `feature` → `app.*`, `navigation.*`, `design` и `feature.*` (только через allowlist);
 * - `core` → `feature.*`, `navigation.*`, `app.*`, `data.*`;
 * - `app` и `navigation` — композиционные корни, без ограничений.
 *
 * Циклы между пакетами `commonMain` запрещены: сильные компоненты связности графа зависимостей
 * пакетов (импорты и FQN-ссылки, Tarjan) размера больше одного валят задачу. `layeringAllowlist`
 * циклы не прощает — он подавляет только нарушения направлений. Сообщение печатает состав
 * каждого SCC и рёбра `file:line` внутри него.
 *
 * Запись в allowlist подавляет все нарушения файла целиком — осознанное упрощение:
 * исключение на файл проще отслеживать, чем построчное. Запись, не подавившая ни одного
 * нарушения (файла нет или нарушений больше нет), валит задачу как мёртвая.
 *
 * Скан ловит `import` и полностью квалифицированные ссылки `ru.agimate.mobile.*`. В FQN-скане
 * строки `package` и `import` исключены, а комментарии и строковые литералы обнуляет
 * `CommonSourceScan`. Проверяется только `commonMain`.
 *
 * Top-level object: вызов из `doLast` не захватывает скрипт и не ломает configuration cache.
 */
object LayeringCheck {
    data class Result(
        val violations: List<String>,
        val cycles: List<String>,
        val deadEntries: List<String>,
    )

    /** root — каталог с исходниками (относительные пути считаются от него). */
    fun run(root: File, allowlist: Map<String, String>): Result {
        val packageRegex = Regex("""^[ \t]*package\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
        val importRegex = Regex(
            """^[ \t]*import\s+([A-Za-z0-9_.*]+)(?:\s+as\s+[A-Za-z0-9_]+)?""",
            RegexOption.MULTILINE,
        )
        val packageOrImportLine = Regex("""^[ \t]*(?:package|import)[ \t].*""", RegexOption.MULTILINE)
        val fqnRegex = Regex("""\bru\.agimate\.mobile\.[A-Za-z0-9_.]+""")
        val allowedCoreForData = listOf(
            "ru.agimate.mobile.core.network",
            "ru.agimate.mobile.core.platform",
            "ru.agimate.mobile.core.ui.text",
            "ru.agimate.mobile.core.di",
            "ru.agimate.mobile.core.views",
        )
        fun scopeOf(pkg: String): String? = when {
            pkg == "ru.agimate.mobile.design" || pkg.startsWith("ru.agimate.mobile.design.") -> "design"
            pkg == "ru.agimate.mobile.data" || pkg.startsWith("ru.agimate.mobile.data.") -> "data"
            pkg == "ru.agimate.mobile.feature" || pkg.startsWith("ru.agimate.mobile.feature.") -> "feature"
            pkg == "ru.agimate.mobile.core" || pkg.startsWith("ru.agimate.mobile.core.") -> "core"
            pkg == "ru.agimate.mobile.app" || pkg.startsWith("ru.agimate.mobile.app.") -> "app"
            pkg == "ru.agimate.mobile.navigation" || pkg.startsWith("ru.agimate.mobile.navigation.") -> "navigation"
            else -> null
        }
        fun ruleFor(fromPkg: String, toPkg: String): String? {
            val from = scopeOf(fromPkg) ?: return null
            if (from == "design") return "design -> ${scopeOf(toPkg) ?: toPkg}"
            val to = scopeOf(toPkg) ?: return null
            return when (from) {
                "data" -> when (to) {
                    "feature", "app", "navigation", "design" -> "data -> $to"
                    "core" -> if (allowedCoreForData.any { toPkg == it || toPkg.startsWith("$it.") }) {
                        null
                    } else {
                        "data -> core"
                    }
                    else -> null
                }
                "feature" -> when (to) {
                    "app", "navigation", "design", "feature" -> "feature -> $to"
                    else -> null
                }
                "core" -> when (to) {
                    "feature", "navigation", "app", "data" -> "core -> $to"
                    else -> null
                }
                else -> null
            }
        }

        val sourceFiles = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .mapNotNull { file ->
                val code = CommonSourceScan.scanCode(file.readText())
                val pkg = packageRegex.find(code)?.groupValues?.get(1) ?: return@mapNotNull null
                Triple(file, pkg, code)
            }
        val internalPackages = sourceFiles.map { it.second }.toSet()

        val violations = mutableListOf<String>()
        val suppressed = mutableMapOf<String, Int>()
        // Рёбра графа пакетов: (fromPkg, toPkg, "relative:line: fromPkg -> toPkg").
        val edges = mutableListOf<Triple<String, String, String>>()
        for ((file, fromPkg, code) in sourceFiles) {
            val relative = file.relativeTo(root).invariantSeparatorsPath
            val allowlisted = allowlist.containsKey(relative)
            for (match in importRegex.findAll(code)) {
                val importPath = match.groupValues[1].removeSuffix(".*")
                // Самый длинный совпадающий префикс: один internal-пакет может быть вложен в другой.
                val toPkg = internalPackages
                    .filter { importPath == it || importPath.startsWith("$it.") }
                    .maxByOrNull { it.length }
                    ?: continue
                val line = code.take(match.range.first).count { it == '\n' } + 1
                if (fromPkg != toPkg) {
                    edges.add(Triple(fromPkg, toPkg, "$relative:$line: $fromPkg -> $toPkg"))
                }
                val rule = ruleFor(fromPkg, toPkg) ?: continue
                if (allowlisted) {
                    suppressed[relative] = (suppressed[relative] ?: 0) + 1
                } else {
                    violations.add("$relative:$line: $fromPkg -> $toPkg [$rule]")
                }
            }
            // FQN-скан: строки package/import обнуляются, иначе легальные импорты считались бы
            // нарушением второй раз. Комментарии и литералы уже обнулил CommonSourceScan.
            val fqnSource = packageOrImportLine.replace(code) { match ->
                match.value.map { if (it == '\n') '\n' else ' ' }.joinToString("")
            }
            for (match in fqnRegex.findAll(fqnSource)) {
                val fqn = match.value
                val toPkg = internalPackages
                    .filter { fqn == it || fqn.startsWith("$it.") }
                    .maxByOrNull { it.length }
                    ?: continue
                if (fromPkg == toPkg) continue
                val line = fqnSource.take(match.range.first).count { it == '\n' } + 1
                edges.add(Triple(fromPkg, toPkg, "$relative:$line: $fromPkg -> $toPkg"))
                val rule = ruleFor(fromPkg, toPkg) ?: continue
                if (allowlisted) {
                    suppressed[relative] = (suppressed[relative] ?: 0) + 1
                } else {
                    violations.add("$relative:$line: $fromPkg -> $toPkg [$rule]")
                }
            }
        }
        val deadEntries = allowlist.keys.filter { (suppressed[it] ?: 0) == 0 }

        // Рекурсивный Tarjan по графу пакетов: пакетов ~40, глубина рекурсии безопасна.
        // Allowlist на циклы не влияет — структурный запрет не прощается пофайлово.
        val adjacency = edges.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        var nextIndex = 0
        val indexOf = mutableMapOf<String, Int>()
        val lowlink = mutableMapOf<String, Int>()
        val onStack = mutableSetOf<String>()
        val stack = ArrayDeque<String>()
        val components = mutableListOf<List<String>>()
        fun strongConnect(node: String) {
            indexOf[node] = nextIndex
            lowlink[node] = nextIndex
            nextIndex++
            stack.addLast(node)
            onStack.add(node)
            for (next in adjacency[node].orEmpty()) {
                if (next !in indexOf) {
                    strongConnect(next)
                    lowlink[node] = minOf(lowlink.getValue(node), lowlink.getValue(next))
                } else if (next in onStack) {
                    lowlink[node] = minOf(lowlink.getValue(node), indexOf.getValue(next))
                }
            }
            if (lowlink.getValue(node) == indexOf.getValue(node)) {
                val component = mutableListOf<String>()
                do {
                    val member = stack.removeLast()
                    onStack.remove(member)
                    component.add(member)
                } while (member != node)
                components.add(component)
            }
        }
        for (node in internalPackages) {
            if (node !in indexOf) strongConnect(node)
        }
        val cycles = components
            .filter { it.size > 1 }
            .map { component ->
                val members = component.sorted()
                val memberSet = members.toSet()
                val internalEdges = edges
                    .filter { it.first in memberSet && it.second in memberSet }
                    .map { it.third }
                    .sorted()
                "Пакетный цикл: ${members.joinToString(", ")}\n" + internalEdges.joinToString("\n")
            }
            .sorted()
        return Result(
            violations = violations,
            cycles = cycles,
            deadEntries = deadEntries,
        )
    }

    /** Готовый текст GradleException или null, если нарушений нет. */
    fun message(result: Result): String? {
        val parts = buildList {
            if (result.violations.isNotEmpty()) {
                add("commonMain нарушает границы пакетов:\n" + result.violations.joinToString("\n"))
            }
            if (result.cycles.isNotEmpty()) {
                add("commonMain содержит циклы пакетов:\n" + result.cycles.joinToString("\n\n"))
            }
            if (result.deadEntries.isNotEmpty()) {
                add("Мёртвые записи allowlist:\n" + result.deadEntries.joinToString("\n"))
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString("\n\n")
    }
}

// Нативный бандл JCEF выбирается по ОС/архитектуре машины сборки: desktop-установщик собирается
// под текущую ОС, а не кросс-компилируется. Поддержаны только цели приёмки; для остальных пар —
// ошибка конфигурации, а не тихий запуск без нативов.
val jcefNatives: Provider<MinimalExternalModuleDependency> = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val isAmd64 = arch == "amd64" || arch == "x86_64"
    val artifact = when {
        os.contains("mac") || os.contains("darwin") -> when (arch) {
            "aarch64", "arm64" -> libs.jcef.natives.macosx.arm64
            else -> if (isAmd64) libs.jcef.natives.macosx.amd64 else null
        }
        os.contains("win") -> if (isAmd64) libs.jcef.natives.windows.amd64 else null
        os.contains("linux") -> if (isAmd64) libs.jcef.natives.linux.amd64 else null
        else -> null
    }
    if (artifact == null) {
        throw GradleException(
            "JCEF: нет нативного бандла для ОС/архитектуры «$os/$arch». " +
                "Поддержаны macOS arm64/x64, Windows x64 и Linux x64.",
        )
    }
    artifact
}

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
                implementation(libs.jcefmaven)
                runtimeOnly(jcefNatives)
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
 * Запрещает платформенные импорты и скрытые JVM/Android/CEF-вызовы в commonMain.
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
        val forbiddenImports = Regex(
            """^import\s+(android\.|androidx\.activity\.|androidx\.browser\.|androidx\.webkit\.|androidx\.compose\.material\.icons\.|java\.|javax\.|okhttp3\.|retrofit2\.|io\.github\.centrifugal\.|ru\.rustore\.|com\.google\.|org\.json\.|org\.cef\.|ru\.agimate\.mobile(\.shared)?\.(R|BuildConfig))""",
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
        // `javax.*` (но не `androidx.*`: после `android` обязан идти точка), `org.cef.*` (включая
        // классы в корне пакета вроде `org.cef.CefApp`) и любые пробелы перед скобкой у
        // `System.currentTimeMillis`.
        val forbiddenCallPatterns = listOf(
            Regex("""System\.currentTimeMillis\s*\("""),
            Regex("""\b(?:android|java|javax)\.[a-z]"""),
            Regex("""\borg\.cef\.[A-Za-z]"""),
        )
        val violations = commonDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                val relative = file.relativeTo(commonDir)
                val source = CommonSourceScan.scanCode(file.readText())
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

// Запись добавляется только с причиной; удалить, когда причина исчезла — мёртвая запись валит задачу.
val layeringAllowlist = mapOf(
    "ru/agimate/mobile/data/session/SessionManager.kt" to "data -> core: координатор сессии использует core.auth, core.push и core.realtime",
    "ru/agimate/mobile/core/push/PushHealth.kt" to "core -> data: DTO push в публичной функции",
    "ru/agimate/mobile/core/push/PushSubscriptions.kt" to "core -> data: оркестратор подписок (перенос отложен)",
    "ru/agimate/mobile/core/realtime/RealtimeEvents.kt" to "core -> data: DTO событий — принятое исключение",
)

val verifyLayering by tasks.registering {
    group = "verification"
    description = "Проверяет запрещённые направления импортов и FQN-ссылок, а также циклы пакетов commonMain"
    val commonDir = layout.projectDirectory.dir("src/commonMain/kotlin").asFile
    val allowlist = layeringAllowlist
    doLast {
        LayeringCheck.message(LayeringCheck.run(commonDir, allowlist))?.let { throw GradleException(it) }
    }
}

val verifyLayeringSelfTest by tasks.registering {
    group = "verification"
    description = "Проверяет verifyLayering на временных фикстурах"
    val selfTestDirProvider = layout.buildDirectory.dir("verifyLayeringSelfTest")
    doLast {
        val selfTestDir = selfTestDirProvider.get().asFile
        selfTestDir.deleteRecursively()
        var caseIndex = 0
        fun fixture(files: Map<String, String>): File {
            val root = File(selfTestDir, "case-${++caseIndex}")
            files.forEach { (path, content) ->
                val file = File(root, path)
                file.parentFile?.mkdirs()
                file.writeText(content)
            }
            return root
        }
        fun check(case: String, condition: Boolean) {
            if (!condition) throw GradleException("verifyLayeringSelfTest: $case")
        }

        // 1. Запрещённое направление data -> feature.
        val forbiddenRoot = fixture(
            mapOf(
                "ru/agimate/mobile/data/D.kt" to
                    "package ru.agimate.mobile.data\n\n" +
                    "import ru.agimate.mobile.feature.x.X\n\n" +
                    "class D(val x: X)\n",
                "ru/agimate/mobile/feature/x/X.kt" to
                    "package ru.agimate.mobile.feature.x\n\n" +
                    "class X\n",
            ),
        )
        val forbidden = LayeringCheck.run(forbiddenRoot, emptyMap())
        check("запрещённое направление: violations.size == 1", forbidden.violations.size == 1)
        check(
            "запрещённое направление: data -> feature",
            forbidden.violations.singleOrNull()?.contains("data -> feature") == true,
        )
        check(
            "запрещённое направление: заголовок message",
            LayeringCheck.message(forbidden)?.startsWith("commonMain нарушает границы пакетов:") == true,
        )
        check("запрещённое направление: cycles пуст", forbidden.cycles.isEmpty())
        check("запрещённое направление: deadEntries пуст", forbidden.deadEntries.isEmpty())

        // 2. Allowlist подавляет нарушение и не считается мёртвой записью.
        val allowedRoot = fixture(
            mapOf(
                "ru/agimate/mobile/data/D.kt" to
                    "package ru.agimate.mobile.data\n\n" +
                    "import ru.agimate.mobile.feature.x.X\n\n" +
                    "class D(val x: X)\n",
                "ru/agimate/mobile/feature/x/X.kt" to
                    "package ru.agimate.mobile.feature.x\n\n" +
                    "class X\n",
            ),
        )
        val allowed = LayeringCheck.run(
            allowedRoot,
            mapOf("ru/agimate/mobile/data/D.kt" to "test"),
        )
        check("allowlist подавляет: violations пуст", allowed.violations.isEmpty())
        check("allowlist подавляет: deadEntries пуст", allowed.deadEntries.isEmpty())
        check("allowlist подавляет: message == null", LayeringCheck.message(allowed) == null)

        // 3. Мёртвые записи: один заголовок и по пути на строку.
        val deadRoot = fixture(
            mapOf(
                "ru/agimate/mobile/core/ui/text/UiText.kt" to
                    "package ru.agimate.mobile.core.ui.text\n\n" +
                    "class UiText\n",
            ),
        )
        val dead = LayeringCheck.run(
            deadRoot,
            mapOf(
                "ru/agimate/mobile/data/A.kt" to "test",
                "ru/agimate/mobile/data/B.kt" to "test",
            ),
        )
        check(
            "мёртвые записи: формат сообщения",
            LayeringCheck.message(dead) ==
                "Мёртвые записи allowlist:\nru/agimate/mobile/data/A.kt\nru/agimate/mobile/data/B.kt",
        )

        // 4. Легальный код не даёт нарушений.
        val cleanRoot = fixture(
            mapOf(
                "ru/agimate/mobile/feature/a/A.kt" to
                    "package ru.agimate.mobile.feature.a\n\n" +
                    "import ru.agimate.mobile.core.ui.text.UiText\n\n" +
                    "class A(val t: UiText)\n",
                "ru/agimate/mobile/core/ui/text/UiText.kt" to
                    "package ru.agimate.mobile.core.ui.text\n\n" +
                    "class UiText\n",
            ),
        )
        val clean = LayeringCheck.run(cleanRoot, emptyMap())
        check("легальный код: violations пуст", clean.violations.isEmpty())
        check("легальный код: cycles пуст", clean.cycles.isEmpty())
        check("легальный код: deadEntries пуст", clean.deadEntries.isEmpty())
        check("легальный код: message == null", LayeringCheck.message(clean) == null)

        // 5. Цикл не прощается allowlist: рёбра подавлены, но файлы живые и цикл в cycles.
        val cycleRoot = fixture(
            mapOf(
                "ru/agimate/mobile/feature/a/A.kt" to
                    "package ru.agimate.mobile.feature.a\n\n" +
                    "import ru.agimate.mobile.feature.b.B\n\n" +
                    "class A(val b: B)\n",
                "ru/agimate/mobile/feature/b/B.kt" to
                    "package ru.agimate.mobile.feature.b\n\n" +
                    "import ru.agimate.mobile.feature.a.A\n\n" +
                    "class B(val a: A)\n",
            ),
        )
        val cycle = LayeringCheck.run(
            cycleRoot,
            mapOf(
                "ru/agimate/mobile/feature/a/A.kt" to "test",
                "ru/agimate/mobile/feature/b/B.kt" to "test",
            ),
        )
        check("цикл не прощается allowlist: violations пуст", cycle.violations.isEmpty())
        check("цикл не прощается allowlist: deadEntries пуст", cycle.deadEntries.isEmpty())
        check("цикл не прощается allowlist: cycles.size == 1", cycle.cycles.size == 1)
        val cycleBlock = cycle.cycles.singleOrNull().orEmpty()
        check(
            "цикл не прощается allowlist: состав SCC",
            cycleBlock.contains("ru.agimate.mobile.feature.a") &&
                cycleBlock.contains("ru.agimate.mobile.feature.b"),
        )
        check(
            "цикл не прощается allowlist: рёбра с якорями",
            cycleBlock.contains("ru/agimate/mobile/feature/a/A.kt:3") &&
                cycleBlock.contains("ru/agimate/mobile/feature/b/B.kt:3"),
        )

        // 6. SCC из трёх пакетов — один блок.
        val tripleRoot = fixture(
            mapOf(
                "ru/agimate/mobile/feature/a/A.kt" to
                    "package ru.agimate.mobile.feature.a\n\n" +
                    "import ru.agimate.mobile.feature.b.B\n\n" +
                    "class A(val b: B)\n",
                "ru/agimate/mobile/feature/b/B.kt" to
                    "package ru.agimate.mobile.feature.b\n\n" +
                    "import ru.agimate.mobile.feature.c.C\n\n" +
                    "class B(val c: C)\n",
                "ru/agimate/mobile/feature/c/C.kt" to
                    "package ru.agimate.mobile.feature.c\n\n" +
                    "import ru.agimate.mobile.feature.a.A\n\n" +
                    "class C(val a: A)\n",
            ),
        )
        val triple = LayeringCheck.run(
            tripleRoot,
            mapOf(
                "ru/agimate/mobile/feature/a/A.kt" to "test",
                "ru/agimate/mobile/feature/b/B.kt" to "test",
                "ru/agimate/mobile/feature/c/C.kt" to "test",
            ),
        )
        check("SCC из трёх пакетов: cycles.size == 1", triple.cycles.size == 1)
        val tripleBlock = triple.cycles.singleOrNull().orEmpty()
        check(
            "SCC из трёх пакетов: все пакеты в одном блоке",
            tripleBlock.contains("ru.agimate.mobile.feature.a") &&
                tripleBlock.contains("ru.agimate.mobile.feature.b") &&
                tripleBlock.contains("ru.agimate.mobile.feature.c"),
        )
        check(
            "SCC из трёх пакетов: рёбра с якорями",
            tripleBlock.contains("ru/agimate/mobile/feature/a/A.kt:3: ru.agimate.mobile.feature.a -> ru.agimate.mobile.feature.b") &&
                tripleBlock.contains("ru/agimate/mobile/feature/b/B.kt:3: ru.agimate.mobile.feature.b -> ru.agimate.mobile.feature.c") &&
                tripleBlock.contains("ru/agimate/mobile/feature/c/C.kt:3: ru.agimate.mobile.feature.c -> ru.agimate.mobile.feature.a"),
        )

        // 7. Полностью квалифицированная ссылка без импорта ловится.
        val fqnRoot = fixture(
            mapOf(
                "ru/agimate/mobile/app/AppGraph.kt" to
                    "package ru.agimate.mobile.app\n\n" +
                    "class AppGraph\n",
                "ru/agimate/mobile/feature/a/A.kt" to
                    "package ru.agimate.mobile.feature.a\n\n" +
                    "class A { val g: ru.agimate.mobile.app.AppGraph? = null }\n",
            ),
        )
        val fqn = LayeringCheck.run(fqnRoot, emptyMap())
        check("FQN: violations.size == 1", fqn.violations.size == 1)
        check(
            "FQN: feature -> app",
            fqn.violations.singleOrNull() ==
                "ru/agimate/mobile/feature/a/A.kt:3: ru.agimate.mobile.feature.a -> " +
                "ru.agimate.mobile.app [feature -> app]",
        )
        check("FQN: cycles пуст", fqn.cycles.isEmpty())
        check("FQN: deadEntries пуст", fqn.deadEntries.isEmpty())

        // 8. FQN в комментарии и строковом литерале не считается нарушением.
        val fqnInertRoot = fixture(
            mapOf(
                "ru/agimate/mobile/app/AppGraph.kt" to
                    "package ru.agimate.mobile.app\n\n" +
                    "class AppGraph\n",
                "ru/agimate/mobile/feature/a/A.kt" to
                    "package ru.agimate.mobile.feature.a\n\n" +
                    "class A {\n" +
                    "    // см. ru.agimate.mobile.app.AppGraph\n" +
                    "    val s = \"ru.agimate.mobile.app.AppGraph\"\n" +
                    "}\n",
            ),
        )
        val fqnInert = LayeringCheck.run(fqnInertRoot, emptyMap())
        check("FQN в комментарии/строке: violations пуст", fqnInert.violations.isEmpty())
        check("FQN в комментарии/строке: cycles пуст", fqnInert.cycles.isEmpty())
        check("FQN в комментарии/строке: deadEntries пуст", fqnInert.deadEntries.isEmpty())
        check("FQN в комментарии/строке: message == null", LayeringCheck.message(fqnInert) == null)

        // 9. FQN в allowlisted-файле подавляется и запись не считается мёртвой.
        val fqnAllowedRoot = fixture(
            mapOf(
                "ru/agimate/mobile/app/AppGraph.kt" to
                    "package ru.agimate.mobile.app\n\n" +
                    "class AppGraph\n",
                "ru/agimate/mobile/feature/a/A.kt" to
                    "package ru.agimate.mobile.feature.a\n\n" +
                    "class A { val g: ru.agimate.mobile.app.AppGraph? = null }\n",
            ),
        )
        val fqnAllowed = LayeringCheck.run(
            fqnAllowedRoot,
            mapOf("ru/agimate/mobile/feature/a/A.kt" to "test"),
        )
        check("FQN в allowlist: violations пуст", fqnAllowed.violations.isEmpty())
        check("FQN в allowlist: deadEntries пуст", fqnAllowed.deadEntries.isEmpty())
        check("FQN в allowlist: message == null", LayeringCheck.message(fqnAllowed) == null)

        // 10. Цикл, образованный только FQN-ссылками (без импортов), виден Tarjan.
        val fqnCycleRoot = fixture(
            mapOf(
                "ru/agimate/mobile/core/f1/A.kt" to
                    "package ru.agimate.mobile.core.f1\n\n" +
                    "class A { val b: ru.agimate.mobile.core.f2.B? = null }\n",
                "ru/agimate/mobile/core/f2/B.kt" to
                    "package ru.agimate.mobile.core.f2\n\n" +
                    "class B { val a: ru.agimate.mobile.core.f1.A? = null }\n",
            ),
        )
        val fqnCycle = LayeringCheck.run(fqnCycleRoot, emptyMap())
        check("FQN-цикл: violations пуст", fqnCycle.violations.isEmpty())
        check("FQN-цикл: deadEntries пуст", fqnCycle.deadEntries.isEmpty())
        check("FQN-цикл: cycles.size == 1", fqnCycle.cycles.size == 1)
        val fqnCycleBlock = fqnCycle.cycles.singleOrNull().orEmpty()
        check(
            "FQN-цикл: состав SCC",
            fqnCycleBlock.contains("ru.agimate.mobile.core.f1") &&
                fqnCycleBlock.contains("ru.agimate.mobile.core.f2"),
        )

        // 11. Import с отступом не теряется между FQN-сканом и импорт-сканом.
        val indentedRoot = fixture(
            mapOf(
                "ru/agimate/mobile/data/D.kt" to
                    "package ru.agimate.mobile.data\n\n" +
                    "    import ru.agimate.mobile.feature.x.X\n\n" +
                    "class D(val x: X)\n",
                "ru/agimate/mobile/feature/x/X.kt" to
                    "    package ru.agimate.mobile.feature.x\n\n" +
                    "class X\n",
            ),
        )
        val indented = LayeringCheck.run(indentedRoot, emptyMap())
        check(
            "import с отступом: data -> feature",
            indented.violations.singleOrNull() ==
                "ru/agimate/mobile/data/D.kt:3: ru.agimate.mobile.data -> " +
                "ru.agimate.mobile.feature.x [data -> feature]",
        )
        check("import с отступом: cycles пуст", indented.cycles.isEmpty())
        check("import с отступом: deadEntries пуст", indented.deadEntries.isEmpty())
    }
}
