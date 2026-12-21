package ru.agimate.mobile.core.platform

/**
 * Что умеет платформа. Код проверяет объявленную возможность, а не платформу:
 * desktop скроет вью-пространство и пуши флагами, а не проверкой ОС.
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
        )
    }
}
