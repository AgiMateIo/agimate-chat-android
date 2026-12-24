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
 * [htmlPreview] — платформа сама показывает HTML-файл из кэша в песочнице приложения; на
 * Android и iOS файл открывает система.
 *
 * На iOS провайдерский вход открывается через `ASWebAuthenticationSession`, возврат приходит по
 * схеме `agimate://auth`.
 */
data class PlatformCapabilities(
    val push: Boolean,
    val agentViews: Boolean,
    val inlineViews: Boolean,
    val htmlPreview: Boolean,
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
            htmlPreview = false,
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
         * Возможности desktop: файлы выбираются системным `JFileChooser`, пространство вью,
         * полноэкранные и инлайн-вью работают на встроенном CEF/Chromium (реализация и проверки
         * на временном probe поверх production-компонентов — см. `docs/kmp-architecture.md`),
         * камера, share-sheet и пуши отсутствуют.
         *
         * **Принятый риск:** renderer sandbox ОС на desktop сейчас НЕ АКТИВЕН — upstream JCEF 152
         * в `Context::Initialize` жёстко ставит `settings.no_sandbox = true`, и все helper-процессы
         * (renderer/GPU/utility) запускаются с `--no-sandbox`. Прикладная песочница вью работает
         * (iframe/CSP/мост/сеть/разрешения), наши `CEF_ARGS` запрещённых флагов не содержат; риск
         * принят решением 2026-12-24 ради включения вью, исправление обязательно в будущем — см.
         * `docs/roadmap.md` (варианты патча/замены JCEF и чек-лист приёмки). При изменении модели
         * угроз флаги `agentViews`/`inlineViews`/`htmlPreview` нужно снова выключить до исправления.
         *
         * `browserAuth = true`: провайдерский вход открывает системный браузер, а возврат приходит
         * на временный loopback-listener `127.0.0.1` (бэкенду нужен путь в
         * `app.oauth.loopback-redirect-paths` — см. `docs/kmp-architecture.md`).
         *
         * `twoPane = true` включает двухпанельную раскладку на широком окне.
         *
         * `htmlPreview = true`: HTML-файл из кэша показывается в CEF-песочнице предпросмотра
         * (`agimateview://preview/document.html`, без обёртки и моста) и наследует тот же принятый
         * риск неактивного renderer sandbox ОС, что и вью.
         */
        val Desktop = PlatformCapabilities(
            push = false,
            agentViews = true,
            inlineViews = true,
            htmlPreview = true,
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
            htmlPreview = false,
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
