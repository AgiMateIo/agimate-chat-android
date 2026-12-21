package ru.agimate.mobile.core.auth

import io.ktor.http.Url
import org.jetbrains.compose.resources.StringResource
import ru.agimate.mobile.shared.generated.resources.*

/** Что приехало в адресе возврата из браузера. */
sealed interface AuthRedirect {
    /** Одноразовый код. Живёт 60 секунд и гасится первым обменом. */
    data class Code(val value: String) : AuthRedirect

    /**
     * Доказательство, что круг к провайдеру прошёл, — но не вход: аккаунт назовёт следующий запрос,
     * заголовком `Authorization`. Живёт 5 минут и тратится один раз.
     *
     * @param provider провайдер, с которым круг прошёл; сервер называет его строчными.
     */
    data class LinkProof(val value: String, val provider: AuthProvider?) : AuthRedirect

    /**
     * Вместо кода пришёл `?error=…`. Приложение обязано это показать как «войти ещё раз», а не
     * зависнуть в ожидании.
     */
    data class Failed(val reason: String) : AuthRedirect

    companion object {
        /**
         * Возвращает null, если ссылка не про авторизацию — обычный запуск по ярлыку.
         *
         * Вход и привязка возвращаются в один и тот же адрес, и различать их приходится по
         * параметру: `code` — это вход, `link_proof` — это привязка. Отдельного адреса под
         * привязку нет намеренно: их пришлось бы держать в белом списке сервера обоими.
         */
        fun parse(url: String?): AuthRedirect? {
            if (url == null) return null
            val uri = runCatching { Url(url) }.getOrNull() ?: return null
            if (!matchesRedirect(uri)) return null
            uri.parameters["code"]?.takeIf { it.isNotBlank() }?.let { return Code(it) }
            uri.parameters["link_proof"]?.takeIf { it.isNotBlank() }?.let {
                return LinkProof(it, AuthProvider.of(uri.parameters["provider"]))
            }
            uri.parameters["error"]?.takeIf { it.isNotBlank() }?.let { return Failed(it) }
            return Failed("invalid_request")
        }

        private fun matchesRedirect(uri: Url): Boolean {
            val scheme = uri.protocol.name
            if (scheme == AuthConfig.SCHEME_REDIRECT_SCHEME) {
                return uri.host == AuthConfig.SCHEME_REDIRECT_HOST
            }
            return scheme == "https" &&
                "$scheme://${uri.host}${uri.encodedPath}" == AuthConfig.appLinkRedirect
        }
    }
}

object AuthConfig {
    const val SCHEME_REDIRECT_SCHEME = "agimate"
    const val SCHEME_REDIRECT_HOST = "auth"

    /**
     * Фолбэк-адрес. Схему может зарегистрировать на себя любое приложение, и PKCE эту дыру не
     * закрывает: он спасает поток, начатый настоящим приложением, — перехваченный код без
     * верифайера бесполезен; в потоке, начатом атакующим, челлендж пришёл в его ссылке, верифайер
     * у него, и уехавший по схеме код обменивается штатно. Поэтому схема временная.
     */
    const val schemeRedirect = "$SCHEME_REDIRECT_SCHEME://$SCHEME_REDIRECT_HOST"

    /**
     * App Link. Проверяется доменом через `/.well-known/assetlinks.json`, присвоить его чужому
     * приложению нельзя — поэтому он предпочтительнее схемы.
     *
     * Константа, а не производная от `API_ORIGIN`: ссылка ведёт на сайт, а не на API. При
     * непрошедшей проверке её открывает браузер, и человек должен увидеть страницу, а не 404.
     * Значение сверяется на сервере точным равенством — ни лишнего слэша, ни query.
     */
    const val appLinkRedirect = "https://www.agimate.io/app/auth"

    /**
     * Адрес возврата, с которым идём на вход. Он же уходит в `redirectUri` при обмене: несовпадение
     * даёт 403 — это часть привязки кода, а не формальность.
     */
    fun redirectUri(useAppLink: Boolean): String =
        if (useAppLink) appLinkRedirect else schemeRedirect
}

/**
 * Провайдеры входа. Отдельного эндпойнта «какие включены» у бэкенда нет — список зашит здесь.
 *
 * Название — ресурс, а не строка: «Яндекс» и «Yandex» это одна и та же компания, написанная на
 * двух языках, и выбирать между ними должна локаль, а не константа.
 *
 * Регистр имени значим в путях API: [code] — идентификатор регистрации у самого провайдера
 * (строчными, им начинается круг), [name] — значение перечисления (заглавными, им провайдера
 * отвязывают).
 *
 * @param offered предлагаем ли этого провайдера как новую дверь. Невыключенный провайдер из
 *                перечисления не исчезает: у кого он уже привязан, тот должен видеть его в списке
 *                способов входа под нормальным названием и уметь отвязать.
 */
enum class AuthProvider(
    val code: String,
    val title: StringResource,
    val offered: Boolean = true,
) {
    GOOGLE("google", Res.string.provider_google),
    YANDEX("yandex", Res.string.provider_yandex),
    VK("vk", Res.string.provider_vk, offered = false),
    GITHUB("github", Res.string.provider_github);

    companion object {
        /** Что показывать кнопками — и на входе, и в привязке. */
        val offered: List<AuthProvider> get() = entries.filter { it.offered }

        /** Понимает оба написания: `github` из редиректа и `GITHUB` из тела ответа. */
        fun of(raw: String?): AuthProvider? {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return null
            return entries.firstOrNull { it.code.equals(value, ignoreCase = true) }
        }
    }
}
