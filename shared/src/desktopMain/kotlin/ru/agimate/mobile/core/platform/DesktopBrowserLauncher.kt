package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.net.URI
import java.net.URLDecoder

/**
 * Desktop-реализация [BrowserLauncher] через [DesktopSystemOpener] (на Linux — `xdg-open`/`gio open`
 * с запасным `java.awt.Desktop`, на macOS и Windows — `java.awt.Desktop`).
 *
 * Адрес проверяется [isSafeWebUrl]: `http` разрешает только dev-конфиг с `allowOriginOverride`,
 * остальные пропускают лишь `https`. Дополнительно отклоняются адреса, у которых в query есть
 * redirect на `agimate://`: desktop не регистрирует эту схему, и открывать такой редирект в
 * браузере незачем. Возврат провайдерского входа на desktop идёт на loopback (`127.0.0.1`), но
 * проверка кастомной схемы остаётся; `false` — браузер не открылся или адрес отклонён.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DesktopBrowserLauncher @Inject constructor(
    private val config: AppConfig,
    private val logger: Logger,
) : BrowserLauncher {
    override suspend fun open(url: String, toolbarColor: Int, darkToolbarColor: Int): Boolean {
        if (!isSafeWebUrl(url, allowInsecure = config.allowOriginOverride)) {
            logger.warn(TAG, "Адрес входа отклонён проверкой схемы")
            return false
        }
        if (hasCustomSchemeRedirect(url)) {
            logger.warn(TAG, "Адрес входа отклонён: redirect на agimate://")
            return false
        }
        return DesktopSystemOpener.browse(URI(url))
    }

    private companion object {
        const val TAG = "DesktopBrowser"
    }
}

/**
 * Есть ли в query хоть какое-то вхождение схемы `agimate:` в сыром или percent-encoded виде.
 *
 * Проверка намеренно грубая и fail-closed: вся query целиком раскодируется повторно (до
 * [MAX_DECODE_PASSES] проходов, пока результат не перестанет меняться), и вхождение `agimate:`
 * ищется в каждой форме без привязки к началу значения или имени параметра — так ловятся и
 * `agimate://`, и одиночное кодирование, и многократное, и вложенная query. Если URI не
 * разбирается, декодирование падает или строки не стабилизировались за отведённые проходы,
 * адрес отклоняется: непонятный адрес не должен уйти в систему.
 */
internal fun hasCustomSchemeRedirect(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return true
    val rawQuery = uri.rawQuery ?: return false
    if (rawQuery.contains(CUSTOM_SCHEME, ignoreCase = true)) return true

    var current = rawQuery
    repeat(MAX_DECODE_PASSES) {
        val decoded = runCatching { URLDecoder.decode(current, Charsets.UTF_8) }.getOrNull()
            ?: return true
        if (decoded == current) return false
        if (decoded.contains(CUSTOM_SCHEME, ignoreCase = true)) return true
        current = decoded
    }
    return true
}

private const val CUSTOM_SCHEME = "agimate:"
private const val MAX_DECODE_PASSES = 5
