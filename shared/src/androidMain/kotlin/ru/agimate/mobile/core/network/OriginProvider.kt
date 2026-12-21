package ru.agimate.mobile.core.network

import android.content.Context
import androidx.core.content.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import ru.agimate.mobile.core.di.ApplicationContext
import ru.agimate.mobile.core.platform.AppConfig

/**
 * Адрес бэкенда. В prod он один и зашит в сборку; в dev его меняют руками — с эмулятора это
 * `10.0.2.2`, с реального телефона LAN-IP машины, и перебилживать ради этого приложение незачем.
 *
 * Адрес не секрет и живёт в обычных SharedPreferences: рядом с зашифрованными токенами ему делать
 * нечего — это лишний повод их потерять.
 */
@SingleIn(AppScope::class)
class OriginProvider @Inject constructor(
    @ApplicationContext context: Context,
    private val config: AppConfig,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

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
        prefs.edit { putString(KEY, normalized) }
        _origin.value = normalized
        return true
    }

    fun reset() {
        prefs.edit { remove(KEY) }
        _origin.value = config.apiOrigin
    }

    private fun readStored(): String =
        if (config.allowOriginOverride) {
            prefs.getString(KEY, null)?.let(::normalize) ?: config.apiOrigin
        } else {
            config.apiOrigin
        }

    private fun normalize(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        val url = withScheme.toHttpUrlOrNull() ?: return null
        return buildString {
            append(url.scheme).append("://").append(url.host)
            if (url.port != HttpUrl.defaultPort(url.scheme)) append(':').append(url.port)
        }
    }

    private companion object {
        const val PREFS = "agimate.origin"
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
 * Вынесено из класса, чтобы правило проверялось тестом без DI и Context.
 */
internal fun resolveFileUrl(url: String, controlBase: String): String =
    if (url.toHttpUrlOrNull() != null) {
        url
    } else {
        controlBase + if (url.startsWith("/")) url else "/$url"
    }
