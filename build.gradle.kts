// Встроенный в AGP 9.5.3 Kotlin — 2.2.10, а coil и markdown-renderer уже собраны Kotlin 2.4:
// компилятор 2.2 не читает их метаданные («actual metadata version is 2.4.0»). Официальный способ
// поднять версию — положить KGP нужной версии в classpath buildscript'а; тогда встроенная
// поддержка Kotlin работает уже на нём. Версии обязаны совпадать с gradle/libs.versions.toml.
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.metro) apply false
    alias(libs.plugins.google.services) apply false
}
