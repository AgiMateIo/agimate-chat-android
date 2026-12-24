package ru.agimate.mobile.core.platform

/**
 * Что умеет платформа. Код проверяет объявленную возможность, а не платформу: например,
 * desktop скрывает пуши и съёмку камерой флагами, а не проверкой ОС.
 *
 * `browserAuth` — провайдерский вход открывает системный браузер, а возврат идёт через
 * платформенный redirect URI. На Android это App Link/схема, на desktop — loopback `127.0.0.1`
 * (бэкенду нужен путь в `app.oauth.loopback-redirect-paths`, см. `docs/kmp-architecture.md`).
 *
 * [blurEffects] — платформа умеет размывать элементы по-настоящему (Android 12+); без него
 * экран заменяет размытие более широким и мягким пятном.
 *
 * [twoPane] — платформа показывает на широком окне две колонки: список агентов слева и
 * диалог/экраны справа.
 *
 * На iOS провайдерский вход открывается через `ASWebAuthenticationSession`, возврат приходит по
 * схеме `agimate://auth`.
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
    val twoPane: Boolean,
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
            twoPane = false,
        )

        /**
         * Возможности desktop: файлы выбираются системным `JFileChooser`, пространство вью и
         * инлайн-вью показываются встроенным CEF/Chromium с тем же контрактом песочницы, что на
         * Android и iOS; камера, share-sheet и пуши отсутствуют.
         *
         * `browserAuth = true`: провайдерский вход открывает системный браузер, а возврат приходит
         * на временный loopback-listener `127.0.0.1` (бэкенду нужен путь в
         * `app.oauth.loopback-redirect-paths` — см. `docs/kmp-architecture.md`).
         *
         * `twoPane = true` включает двухпанельную раскладку на широком окне.
         */
        val Desktop = PlatformCapabilities(
            push = false,
            agentViews = true,
            inlineViews = true,
            photoCapture = false,
            filePicker = true,
            shareSheet = false,
            clipboard = true,
            browserAuth = true,
            appLink = false,
            blurEffects = true,
            twoPane = true,
        )

        /** Возможности iOS: пуши отключены в v1; вью, камера, файлы и share-sheet доступны. */
        val Ios = PlatformCapabilities(
            push = false,
            agentViews = true,
            inlineViews = true,
            photoCapture = true,
            filePicker = true,
            shareSheet = true,
            clipboard = true,
            browserAuth = true,
            appLink = false,
            blurEffects = true,
            twoPane = false,
        )
    }
}
