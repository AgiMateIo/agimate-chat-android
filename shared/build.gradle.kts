import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.metro)
}

// BOM объявляется один раз: `platform(...)` — метод DependencyHandler, а в source set dependencies его нет.
val composeBom = project.dependencies.platform(libs.androidx.compose.bom)

kotlin {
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
            implementation(libs.compose.components.resources)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.okio)
            implementation(libs.ktor.client.core)
            implementation(libs.kotlinx.atomicfu)
            implementation(libs.metro.runtime)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.lifecycle.runtime.ktx)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.androidx.lifecycle.viewmodel.compose)
            implementation(composeBom)
            implementation(libs.androidx.compose.ui)
            implementation(libs.androidx.compose.ui.graphics)
            implementation(libs.androidx.compose.ui.tooling.preview)
            implementation(libs.androidx.compose.material3)
            implementation(libs.androidx.compose.material.icons.extended)
            implementation(libs.androidx.navigation.compose)
            implementation(libs.androidx.browser)
            implementation(libs.androidx.webkit)
            implementation(libs.metro.viewmodel.compose)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.okhttp)
            implementation(libs.okhttp.logging)
            implementation(libs.retrofit)
            implementation(libs.retrofit.serialization)
            implementation(libs.centrifuge)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.okhttp)
            implementation(libs.markdown.renderer)
            implementation(libs.markdown.renderer.m3)
            implementation(libs.rustore.universalpush)
            implementation(libs.rustore.universalrustore)
            implementation(libs.rustore.universalfcm)
            // Пин транзитивного WorkManager из пуш-SDK — почему, рассказано у версии в каталоге.
            implementation(libs.androidx.work.runtime)
        }
        getByName("desktopMain").dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.junit)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.okhttp.mockwebserver)
            implementation(libs.turbine)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            implementation(libs.ktor.client.mock)
        }
    }
}

compose.resources {
    packageOfResClass = "ru.agimate.mobile.shared.generated.resources"
}

val verifyCommonPurity by tasks.registering {
    group = "verification"
    description = "Запрещает платформенные импорты в commonMain"
    val commonDir = layout.projectDirectory.dir("src/commonMain/kotlin").asFile
    doLast {
        val forbidden = Regex(
            """^import\s+(android\.|java\.|javax\.|okhttp3\.|retrofit2\.|io\.github\.centrifugal\.|ru\.rustore\.|com\.google\.|coil3\.|org\.json\.|ru\.agimate\.mobile(\.shared)?\.(R|BuildConfig))""",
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
