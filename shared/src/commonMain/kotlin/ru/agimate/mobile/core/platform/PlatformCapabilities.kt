package ru.agimate.mobile.core.platform

/**
 * Что умеет платформа. Код проверяет объявленную возможность, а не платформу:
 * desktop скроет вью-пространство и пуши флагами, а не проверкой ОС.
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
         * Временный набор фаз 4 для desktop: push, вью и файлы появятся в фазе 5.
         *
         * `browserAuth = false`: OAuth через loopback-слушатель на desktop ещё не реализован,
         * поэтому кнопки входа и привязки через провайдеров скрыты. Фаза 5 включит флаг вместе
         * с loopback.
         */
        val Desktop = PlatformCapabilities(
            push = false,
            agentViews = false,
            inlineViews = false,
            photoCapture = false,
            filePicker = false,
            shareSheet = false,
            clipboard = true,
            browserAuth = false,
            appLink = false,
            blurEffects = true,
        )
    }
}
