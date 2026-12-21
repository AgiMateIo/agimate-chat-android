package ru.agimate.mobile.core.network

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import kotlinx.serialization.json.Json
import ru.agimate.mobile.core.auth.TokenRefresher
import ru.agimate.mobile.core.auth.TokenStore
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.HttpEngine
import ru.agimate.mobile.core.platform.LocaleProvider
import ru.agimate.mobile.core.platform.Logger

/** Клиент без авторизации: обмен кода, обновление, логаут. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PlainClient

/** Клиент с `Authorization` и обновлением по 401 — всё остальное API. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AuthedClient

/**
 * Клиент для скачивания вложений. Без origin, `Authorization`, `Accept-Language` и проверки
 * портала, и это принципиально.
 *
 * Подстановка origin переписала бы хост у пресайненной ссылки в хранилище, и запрос ушёл бы за
 * файлом в API. `Authorization` там тоже лишний: подпись уже внутри адреса, а хранилище на запрос
 * с двумя способами авторизации отвечает отказом. `Accept-Language` здесь тоже ни при чём: за этим
 * адресом лежит байтовое содержимое файла, а не текст для человека. Оставлены только повтор на
 * обрыве и отладочный лог.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class FileClient

/**
 * Три профиля HTTP-клиента. Порядок плагинов — снаружи внутрь:
 * [retryPlugin] → [originPlugin] → [authPlugin] → [acceptLanguagePlugin] →
 * [foreignResponsePlugin] → [loggingPlugin].
 *
 * Повторы снаружи всего: каждая попытка заново проходит подстановку origin и `Authorization`.
 * Подмена портала внутри повторов: такой ответ становится ошибкой связи и повторяется по общему
 * правилу — то есть только для `GET` и `HEAD`. Лог внутри всех плагинов, чтобы видеть реально
 * уходящий запрос и каждую попытку.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object NetworkModule {

    @Provides
    @SingleIn(AppScope::class)
    fun json(): Json = ApiJson

    @Provides
    @SingleIn(AppScope::class)
    @PlainClient
    fun plainClient(
        engine: HttpEngine,
        origins: OriginProvider,
        locales: LocaleProvider,
        logger: Logger,
        config: AppConfig,
    ): HttpClient = HttpClient(engine.create()) {
        install(HttpTimeout) {
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
        }
        install(retryPlugin())
        install(originPlugin(origins))
        install(acceptLanguagePlugin(locales))
        install(foreignResponsePlugin())
        install(loggingPlugin(logger, config.debug))
    }

    @Provides
    @SingleIn(AppScope::class)
    @AuthedClient
    fun authedClient(
        engine: HttpEngine,
        origins: OriginProvider,
        store: TokenStore,
        refresher: TokenRefresher,
        locales: LocaleProvider,
        logger: Logger,
        config: AppConfig,
    ): HttpClient = HttpClient(engine.create()) {
        install(HttpTimeout) {
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            connectTimeoutMillis = 15_000
            // Отправка сообщения синхронная: маршрутизация происходит внутри запроса, поэтому
            // ответа можно ждать заметно дольше обычного. Загрузка файла — до 50 МБ.
            socketTimeoutMillis = 90_000
        }
        install(retryPlugin())
        install(originPlugin(origins))
        install(authPlugin(store, refresher))
        install(acceptLanguagePlugin(locales))
        install(foreignResponsePlugin())
        install(loggingPlugin(logger, config.debug))
    }

    @Provides
    @SingleIn(AppScope::class)
    @FileClient
    fun fileClient(
        engine: HttpEngine,
        logger: Logger,
        config: AppConfig,
    ): HttpClient = HttpClient(engine.create()) {
        install(HttpTimeout) {
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            connectTimeoutMillis = 15_000
            // Вложение — до 50 МБ, и качается оно в файл, а не в разбор JSON.
            socketTimeoutMillis = 120_000
        }
        // Обрыв повторяется, как прежний retryOnConnectionFailure(true), но статусы — нет.
        install(retryPlugin(retryOnStatus = false))
        install(loggingPlugin(logger, config.debug))
    }
}
