package ru.agimate.mobile.core.network

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.auth.AuthApi
import java.util.concurrent.TimeUnit

/** Клиент без авторизации: обмен кода, обновление, логаут. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PlainClient

/** Клиент с `Authorization` и обновлением по 401 — всё остальное API. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AuthedClient

/**
 * Клиент для скачивания вложений — без единого интерсептора, и это принципиально.
 *
 * Подстановка origin переписала бы хост у пресайненной ссылки в хранилище, и запрос ушёл бы за
 * файлом в API. `Authorization` там тоже лишний: подпись уже внутри адреса, а хранилище на запрос
 * с двумя способами авторизации отвечает отказом. `Accept-Language` здесь тоже не при чём: за этим
 * адресом лежит байтовое содержимое файла, а не текст для человека.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class FileClient

@ContributesTo(AppScope::class)
@BindingContainer
object NetworkModule {

    @Provides
    @SingleIn(AppScope::class)
    fun json(): Json = ApiJson

    @Provides
    @SingleIn(AppScope::class)
    fun loggingInterceptor(config: AppConfig): HttpLoggingInterceptor = HttpLoggingInterceptor().apply {
        // В релизе не логируется ничего. В отладке — заголовки: с вычеркнутым `Authorization` они
        // безопасны и говорят больше, чем строка запроса, а `BODY` тащил бы в logcat текст
        // переписки и тела токенов.
        level = if (config.debug) HttpLoggingInterceptor.Level.HEADERS
        else HttpLoggingInterceptor.Level.NONE
        redactHeader("Authorization")
        redactHeader("Cookie")
    }

    @Provides
    @SingleIn(AppScope::class)
    @PlainClient
    fun plainClient(
        retry: RetryInterceptor,
        origin: OriginInterceptor,
        language: AcceptLanguageInterceptor,
        foreign: ForeignResponseInterceptor,
        logging: HttpLoggingInterceptor,
    ): OkHttpClient = OkHttpClient.Builder()
        // Ретраи снаружи всего: каждая попытка заново проходит подстановку origin и авторизацию.
        .addInterceptor(retry)
        .addInterceptor(origin)
        .addInterceptor(language)
        // Внутри ретраев: подменённый порталом ответ становится ошибкой связи, и повтор идёт по
        // общему правилу — то есть только для GET и HEAD.
        .addInterceptor(foreign)
        .addInterceptor(logging)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // Повторы — дело [RetryInterceptor] и только его. Почему собственные повторы OkHttp здесь
        // выключены, рассказано там же: они не различают методов и пересылают в том числе `POST`.
        .retryOnConnectionFailure(false)
        .build()

    @Provides
    @SingleIn(AppScope::class)
    @AuthedClient
    fun authedClient(
        retry: RetryInterceptor,
        origin: OriginInterceptor,
        auth: AuthInterceptor,
        language: AcceptLanguageInterceptor,
        authenticator: TokenAuthenticator,
        foreign: ForeignResponseInterceptor,
        logging: HttpLoggingInterceptor,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(retry)
        .addInterceptor(origin)
        .addInterceptor(auth)
        .addInterceptor(language)
        .authenticator(authenticator)
        .addInterceptor(foreign)
        .addInterceptor(logging)
        .connectTimeout(15, TimeUnit.SECONDS)
        // Отправка сообщения синхронная: маршрутизация происходит внутри запроса, поэтому ответа
        // можно ждать заметно дольше обычного. Загрузка файла — до 50 МБ.
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        // См. [RetryInterceptor]: повторяем только идемпотентное и только своим слоем.
        .retryOnConnectionFailure(false)
        .build()

    @Provides
    @SingleIn(AppScope::class)
    @FileClient
    fun fileClient(logging: HttpLoggingInterceptor): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(logging)
        .connectTimeout(15, TimeUnit.SECONDS)
        // Вложение — до 50 МБ, и качается оно в файл, а не в разбор JSON.
        .readTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Provides
    @SingleIn(AppScope::class)
    @PlainClient
    fun plainRetrofit(@PlainClient client: OkHttpClient, json: Json): Retrofit =
        retrofit(client, json)

    @Provides
    @SingleIn(AppScope::class)
    @AuthedClient
    fun authedRetrofit(@AuthedClient client: OkHttpClient, json: Json): Retrofit =
        retrofit(client, json)

    @Provides
    @SingleIn(AppScope::class)
    fun authApi(@PlainClient retrofit: Retrofit): AuthApi = retrofit.create(AuthApi::class.java)

    private fun retrofit(client: OkHttpClient, json: Json): Retrofit = Retrofit.Builder()
        .baseUrl(OriginInterceptor.PLACEHOLDER_BASE_URL)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
}
