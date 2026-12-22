package ru.agimate.mobile.core.platform

/**
 * Что умеет платформа. Код проверяет объявленную возможность, а не платформу:
 * desktop скроет вью-пространство и пуши флагами, а не проверкой ОС.
 *
 * `browserAuth` — провайдерский вход открывает системный браузер, а возврат идёт через
 * платформенный redirect URI. На Android это App Link/схема, на desktop — loopback `127.0.0.1`
 * (нужна поддержка в бэкенде, см. `docs/kmp-architecture.md` и локальный tmpspec
 * `docs/tmpspec/desktop-oauth-loopback-backend.md`).
 *
 * [blurEffects] — платформа умеет размывать элементы по-настоящему (Android 12+); без него
 * экран заменяет размытие более широким и мягким пятном.
 */
data class PlatformCapabilities(
    val push: Boolean,
    val agentViews: Boolean,
    val inlineViews: Boolean,
    val photoCapture: Boolean,
    val filePicker: Boolean,
    val shareSheet: Boolean,
    val clipboard: Boolean,
    val browserAuth: Boolean,
    val appLink: Boolean,
    val blurEffects: Boolean,
) {
    companion object {
        val Android = PlatformCapabilities(
            push = true,
            agentViews = true,
            inlineViews = true,
            photoCapture = true,
            filePicker = true,
            shareSheet = true,
            clipboard = true,
            browserAuth = true,
            appLink = true,
            blurEffects = true,
        )

        /**
         * Возможности desktop: push, вью и файловый выбор появятся в фазе 5 (`filePicker` остаётся
         * `false` до Task 5).
         *
         * `browserAuth = true`: провайдерский вход открывает системный браузер, а возврат приходит
         * на временный loopback-listener `127.0.0.1` (нужна поддержка в бэкенде — см.
         * `docs/kmp-architecture.md` и локальный `docs/tmpspec/desktop-oauth-loopback-backend.md`).
         */
        val Desktop = PlatformCapabilities(
            push = false,
            agentViews = false,
            inlineViews = false,
            photoCapture = false,
            filePicker = false,
            shareSheet = false,
            clipboard = true,
            browserAuth = true,
            appLink = false,
            blurEffects = true,
        )
    }
}
