package ru.agimate.mobile.core.network

import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import ru.agimate.mobile.core.platform.LocaleProvider

/**
 * `Accept-Language` на каждый запрос к API.
 *
 * Приложение умеет говорить на языке, выбранном человеком, а сервер про этот выбор не знал вовсе:
 * нотисы агента бэкенд берёт из `messages*.properties` по настройке развёртывания — то есть человек
 * с английским интерфейсом получал русский текст. control-api читает заголовок для языка системного
 * контента (`ContentLanguageResolver`): берёт первый поддержанный язык по весу и сравнивает только
 * основной субтег — поэтому региональный `en-US` и хвост из языков телефона ему не мешают. Пока от
 * этого зависят только навыки, которые платформа сама привязывает агенту без пресета; галерея
 * пресетов и навыки отдаются на языке развёртывания.
 *
 * Заодно язык уезжает вместе с регистрацией подписки на пуши — она идёт этим же клиентом, и
 * отдельного поля в теле для этого не нужно.
 *
 * Заголовок собирается на каждой попытке: клиент живёт от старта процесса, а язык меняется на
 * ходу — и выбором в профиле, и настройками телефона.
 */
fun acceptLanguagePlugin(locales: LocaleProvider): ClientPlugin<Unit> =
    createClientPlugin("AgiAcceptLanguage") {
        on(Send) { request ->
            request.headers[HttpHeaders.AcceptLanguage] =
                acceptLanguage(locales.preferredTag, locales.systemTags)
            proceed(request)
        }
    }

/**
 * Значение заголовка из выбранного языка и списка предпочтений телефона.
 *
 * Отдельной функцией, потому что вся содержательная часть здесь: порядок, вес и то, что выбранный
 * язык не должен появиться в списке дважды. Платформа в этом не участвует — значит, и проверять
 * это можно без неё.
 */
internal fun acceptLanguage(preferred: String, system: List<String>): String {
    val rest = system
        .map(String::trim)
        .filter { it.isNotEmpty() && it != preferred }
        .distinct()
        .take(MAX_FALLBACKS)
    // Вес по убыванию, а не голый порядок: без `q` все языки списка формально равноценны, и
    // разбирать его сервер вправе как угодно.
    return (listOf(preferred) + rest)
        .mapIndexed { index, tag -> if (index == 0) tag else "$tag;q=0.${10 - index}" }
        .joinToString(", ")
}

/** Дальше третьего запасного языка список ничего не сообщает, а заголовок растёт. */
private const val MAX_FALLBACKS = 3
