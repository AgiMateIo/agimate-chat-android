import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.metro)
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
        getByName("desktopMain").dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kotlinx.coroutines.swing)
        }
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

/**
 * Запрещает платформенные импорты в commonMain.
 *
 * `coil3.*` разрешён: Coil 3 — мультиплатформенная библиотека (`coil-compose`,
 * `coil-network-ktor3`).
 */
val verifyCommonPurity by tasks.registering {
    group = "verification"
    description = "Запрещает платформенные импорты в commonMain"
    val commonDir = layout.projectDirectory.dir("src/commonMain/kotlin").asFile
    doLast {
        val forbidden = Regex(
            """^import\s+(android\.|java\.|javax\.|okhttp3\.|retrofit2\.|io\.github\.centrifugal\.|ru\.rustore\.|com\.google\.|org\.json\.|ru\.agimate\.mobile(\.shared)?\.(R|BuildConfig))""",
            RegexOption.MULTILINE,
        )
        val violations = commonDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                forbidden.findAll(file.readText()).map { match ->
                    "${file.relativeTo(commonDir)}: ${match.value.lineSequence().first()}"
                }
            }
            .toList()
        if (violations.isNotEmpty()) {
            throw GradleException("commonMain содержит запрещённые импорты:\n" + violations.joinToString("\n"))
        }
    }
}
