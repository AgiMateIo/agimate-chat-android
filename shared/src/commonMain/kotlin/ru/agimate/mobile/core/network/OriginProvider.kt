package ru.agimate.mobile.core.network

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.SettingsStore

/**
 * Адрес бэкенда. В prod он один и зашит в сборку; в dev его меняют руками — с эмулятора это
 * `10.0.2.2`, с реального телефона LAN-IP машины, и перебилживать ради этого приложение незачем.
 *
 * Адрес не секрет и живёт в обычных настройках: рядом с зашифрованными токенами ему делать
 * нечего — это лишний повод их потерять.
 */
@SingleIn(AppScope::class)
class OriginProvider @Inject constructor(
    private val settings: SettingsStore,
    private val config: AppConfig,
) {
    private val _origin = MutableStateFlow(readStored())
    val origin: StateFlow<String> = _origin.asStateFlow()

    val current: String get() = _origin.value

    /** Базовый адрес user-api: `<origin>/user`. */
    val userBase: String get() = current.trimEnd('/') + "/user"

    /** Базовый адрес control-api: `<origin>/control`. */
    val controlBase: String get() = current.trimEnd('/') + "/control"

    /** Полный адрес содержимого вложения. Правило — в [resolveFileUrl]. */
    fun fileUrl(url: String): String = resolveFileUrl(url, controlBase)

    fun override(value: String): Boolean {
        if (!config.allowOriginOverride) return false
        val normalized = normalize(value) ?: return false
        settings.putString(FILE, KEY, normalized)
        _origin.value = normalized
        return true
    }

    fun reset() {
        settings.remove(FILE, KEY)
        _origin.value = config.apiOrigin
    }

    private fun readStored(): String =
        if (config.allowOriginOverride) {
            settings.getString(FILE, KEY)?.let(::normalize) ?: config.apiOrigin
        } else {
            config.apiOrigin
        }

    /** Приводит введённый адрес к виду, который хранится; `null` — это не адрес API. */
    internal fun normalize(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isWhitespace() }) return null
        if (trimmed.endsWith(':')) return null
        val withScheme = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            // Чужая схема — не адрес нашего API; не превращаем `ftp://host` в `http://ftp://host`.
            trimmed.contains("://") -> return null
            else -> "http://$trimmed"
        }
        val url = runCatching { Url(withScheme) }.getOrNull() ?: return null
        val protocol = url.protocolOrNull ?: return null
        if (protocol != URLProtocol.HTTP && protocol != URLProtocol.HTTPS) return null
        if (url.host.isEmpty()) return null
        return buildString {
            append(protocol.name).append("://").append(url.host)
            if (url.port != protocol.defaultPort) append(':').append(url.port)
        }
    }

    private companion object {
        const val FILE = "agimate.origin"
        const val KEY = "origin"
    }
}

/**
 * Чистая половина [OriginProvider.fileUrl]: во что превращается `url` вложения.
 *
 * Вид адреса выбирает сервер, и **оба приходят вперемешку в одном ответе**. Относительный — путь
 * **без** префикса `/control`, к нему приклеивается `<origin>/control`. Абсолютный — пресайненная
 * ссылка прямо в объектное хранилище, её нельзя трогать вовсе: приклеенный origin даёт мусор вида
 * `https://api.agimate.io/control https://s3.…`. Относительный вариант остаётся штатным запасным
 * путём (например, у файла не проставлен mime), а не признаком сбоя.
 *
 * Подпись в обоих случаях внутри самого адреса (наш `exp`+`sig` либо SigV4 хранилища) — заголовки
 * не нужны, ссылка годится прямо в загрузчик картинок.
 *
 * Вынесено из класса, чтобы правило проверялось тестом без DI.
 */
internal fun resolveFileUrl(url: String, controlBase: String): String {
    val hasHttpScheme = url.startsWith("http://", ignoreCase = true) ||
        url.startsWith("https://", ignoreCase = true)
    val absolute = hasHttpScheme && runCatching { Url(url) }
        .getOrNull()
        ?.let { it.host.isNotEmpty() } == true
    return if (absolute) {
        url
    } else {
        controlBase + if (url.startsWith("/")) url else "/$url"
    }
}
