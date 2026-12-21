# Архитектура KMP: общий код и платформы

`:shared` разделён на `commonMain` — логику, которую можно компилировать без Android, — и
`androidMain` — Android-реализации платформенных контрактов и Compose-интерфейс. `androidApp` —
тонкая оболочка (Application, Activity, флейворы, `BuildConfig`, resources приложения). Цель
`desktop` пока не имеет своего приложения: она компилирует `commonMain` и прогоняет общие тесты
на обычной JVM, чтобы отделить общий код от Android.

## Слои и направление зависимостей

```
androidApp        оболочка: Activity/Application, флейворы, BuildConfig, res, androidTest
    │
    ▼
:shared androidMain   Compose-экраны, ViewModel, навигация, реализации core/platform,
    │                 Android-транспорты (Centrifuge, пуши), шрифты и иконка уведомления
    ▼
:shared commonMain    контракты core/platform, core/network (Ktor), core/auth, core/files,
                      core/realtime, core/push, core/share, core/views (протокол и CSP),
                      core/ui/text (UiText), data/*, feature/chat (чистые контроллеры)
```

Зависимости идут только сверху вниз. `commonMain` не знает ни об `androidMain`, ни об
`androidApp`: вместо `Context`, `Intent`, `BuildConfig` и `R` он получает платформенные
возможности через интерфейсы `core/platform` и DI (Metro, `AppScope`), строки — через
`composeResources` и `UiText`. Внешние зависимости `commonMain` — только общие библиотеки:
`kotlinx.coroutines`, `kotlinx.serialization`, `kotlinx.datetime`, `kotlinx-io`, `okio`, `atomicfu`,
`ktor-client-core`, `compose.runtime`, `compose.components.resources`, `metro.runtime`.

UI и навигация пока живут в `androidMain`; вместе с ними там остаются `ViewModel` экранов. Чистые
части, вынесенные из них (например, `ChatRows.kt`, `StarterPreview.kt`), лежат в `commonMain` в
том же пакете — так вызовы на экранах не меняются.

## Чистота commonMain и `verifyCommonPurity`

В `commonMain` запрещены импорты `android.*`, `java.*`, `javax.*`, `okhttp3.*`, `retrofit2.*`,
`io.github.centrifugal.*`, `ru.rustore.*`, `com.google.*`, `coil3.*`, `org.json.*`, а также
`R` и `BuildConfig`. Вместо JVM-API — общие: `kotlin.time.Instant` (не `java.time.Instant`),
`kotlin.uuid.Uuid` (не `java.util.UUID`), `okio` для потоков и байтов, `kotlinx.datetime` для
дат, `kotlinx.atomicfu` для синхронных блокировок.

Проверка запускается задачей:

```bash
./gradlew :shared:verifyCommonPurity
```

Она обходит `shared/src/commonMain/kotlin` и падает со списком «файл: строка» для каждого
запрещённого импорта. Регулярное выражение живёт в `shared/build.gradle.kts`; CI выполняет задачу
в том же шаге, что и тесты.

## Как добавить платформенный контракт

1. **Контракт** — в `shared/src/commonMain/kotlin/ru/agimate/mobile/core/platform/`. Интерфейс
   (при необходимости с чистыми функциями рядом) и KDoc: смысл, семантика ошибок и отсутствия
   значения, строка «Временная Android-реализация — `ИмяКласса`». В сигнатурах только общие типы:
   `String`, `ByteArray`, доменные модели, suspend-функции для ввода-вывода.
2. **Android-реализация** — в `shared/src/androidMain/kotlin/ru/agimate/mobile/core/platform/` (или
   в пакете своей подсистемы, как `core/network/AndroidNetworkMonitor`). Класс с
   `@Inject constructor(...)`, помеченный `@SingleIn(AppScope::class)` и
   `@ContributesBinding(AppScope::class)`. `Context` берётся через
   `@param:ApplicationContext private val context: Context`. Если у класса несколько супертипов,
   как у `AndroidAppVisibility`, привязка пишется явно `@Provides` в `AndroidBindings` с нужным
   типом. Долгоживущий синглтон не должен держать `Activity`; процессные входы (`Application`,
   `AppConfig`, класс основной активности) приходят через `AndroidPlatformDeps` и `AndroidBindings`.
3. **Фейк** — в `shared/src/commonTest/kotlin/ru/agimate/mobile/testing/Fakes.kt` (там уже лежат
   `InMemorySettingsStore`, `FakeSecretCipher`, `FakeCrypto`, `RecordingLogger`,
   `FakeLocaleProvider`, `MutableNetworkMonitor`, `FakeRealtimeTransport`, `FakeTokenStore`). Фейк
   повторяет контракт, включая имена файлов/ключей хранения и смысл «секрета нет».
4. **Тесты** — общая логика проверяется в `commonTest` с фейком; то, что проверяется только на
   Android-рантайме или связано с Android-хостом, остаётся в `androidHostTest`/`androidTest`.
5. **Проверка** — `:shared:compileKotlinDesktop`, `:shared:desktopTest`,
   `:shared:verifyCommonPurity`, затем сборка Android-цели.

## Как добавить строку

Строки живут в ресурсах Compose Multiplatform:

- `shared/src/commonMain/composeResources/values/strings.xml` — английский, он же запасной для
  любой локали без своей папки;
- `shared/src/commonMain/composeResources/values-ru/strings.xml` — русский.

Ключ и его позиция должны совпадать в обоих файлах. Доступ идёт через сгенерированный пакет
`ru.agimate.mobile.shared.generated.resources` (`Res.string.<key>`), имя пакета задано
`packageOfResClass` в `shared/build.gradle.kts`. В общем и Android-коде `:shared` не используют
`R.string`/`R.plurals`; `app_name` остаётся исключением в `androidApp/src/main/res/values/`.
До фазы 4 шрифты и иконка уведомления лежат в `shared/src/androidMain/res/`, поэтому `Type.kt` и
`PushNotifier.kt` по-прежнему обращаются к `R.font` и `R.drawable` — к строкам это отношения не
имеет.

- В Composable — `stringResource(Res.string.key)` или `UiText.resolve()`.
- В моделях, ViewModel и слое данных — `UiText` из
  `shared/src/commonMain/kotlin/ru/agimate/mobile/core/ui/text/UiText.kt`:
  `uiText(Res.string.key, args...)` для своей строки и `uiText(value)` (`UiText.Raw`) только для
  готового внешнего текста — ответа сервера, имени файла, названия провайдера.
- `UiText.Res.resolve()` разворачивает строку в composable-контексте, `resolveText()` — в
  suspend-коде без Compose (уведомления, «поделиться», системные сервисы). Вложенные `UiText`
  в аргументах разворачиваются тоже.

`TranslationParityTest` в `:shared:testAndroidHostTest` разбирает оба XML и требует одинакового
набора переводимых ключей: он заменяет `MissingTranslation` для `:shared`, которую lint не
проверяет (lint покрывает только оболочку `androidApp`). `ComposeResourcesSmokeTest` в
`desktopTest` проверяет, что ресурсы сгенерированы и читаются на JVM; Android-хост-JVM не умеет
читать Compose-ресурсы, поэтому на Android они проверяются сборкой и устройством. Для новой
локали, кроме папки `values-<code>`, обновите `localeFilters` в `androidApp/build.gradle.kts`,
`AppLanguage` и `TranslationParityTest`.

## Ktor-плагины и их порядок

Клиенты собираются в `core/network/NetworkModule.kt`: `@PlainClient` (обмен кода, обновление,
логаут), `@AuthedClient` (основной API с `Authorization` и обновлением по 401), `@FileClient`
(скачивание вложений по пресигненной ссылке). Свои плагины написаны через
`createClientPlugin(…)` с обработчиком `on(Send)`: повтор проходит через `on(Send)` заново, и
внутренние плагины видят подставленные снаружи значения. Порядок установки — снаружи внутрь:

1. **`retryPlugin`** — снаружи всего. Повторяет только `GET`/`HEAD`, на `5xx`, `429` и обрыве
   связи, до трёх попыток с паузами 500 и 1000 мс; каждая попытка заново проходит `origin`,
   `Authorization` и `Accept-Language`. `CancellationException` не перехватывает. Для
   `FileClient` вызывается с `retryOnStatus = false` — повторяются только обрывы.
2. **`originPlugin`** — подставляет схему, хост и порт из `OriginProvider.current` на каждой
   попытке (в запросе зашит `PLACEHOLDER_BASE_URL`); путь не трогает: хвостовой слэш значим, а
   динамические сегменты кодируются через `pathSegment`.
3. **`authPlugin`** — на каждой попытке ставит `Authorization: Bearer …` из `TokenStore`. На
   `401` один раз запускает `TokenRefresher.refresh` (обновление однопоточное, single-flight),
   закрывает тело старого ответа и повторяет запрос со свежим токеном; атрибут `AuthRetried`
   не даёт зациклиться, а неудача обновления оставляет исходный `401`.
4. **`acceptLanguagePlugin`** — собирает `Accept-Language`: выбранный язык первым, затем до трёх
   языков системы с убывающим весом `q`, без дублей. Считается на каждой попытке, потому что язык
   может смениться в рантайме.
5. **`foreignResponsePlugin`** — на успешный ответ с не-JSON `Content-Type` (портал Wi-Fi,
   балансировщик) закрывает тело и бросает `IOException`, который выше превращается в
   `ApiException.Offline`. Тело не читается; `204` и ответы без типа проходят.
6. **`loggingPlugin`** — внутри всех, только в отладке. Пишет метод, адрес и заголовки запроса и
   ответа через `Logger`, вычёркивая `Authorization` и `Cookie`; тела не логируются. Стоит в
   `on(Send)`, чтобы видеть подставленные заголовки и каждую попытку.

`HttpTimeout` ставится отдельно в каждом клиенте: запрос без общего таймаута, connect 15 с,
socket 30 с (у авторизованного — 90 с из-за синхронной отправки сообщения и загрузки до 50 МБ, у
файлового — 120 с). `FileClient` не получает `origin`, `auth`, `accept-language` и
`foreignResponse`: пресигненная ссылка не должна переписываться, а по её адресу лежит файл, а не
JSON. Движок приходит через контракт `HttpEngine`: в `androidMain` это `OkHttpHttpEngine` поверх
Ktor OkHttp, в тестах — `MockEngine` (`mockClient` в `commonTest/core/network/TestHttp.kt`).
Ошибки статуса `requestApi`/`requestApiContent`/`requestRaw` превращают в `ApiException.of` с
текстом сервера, обрывы — в `ApiException.Offline`.

Новый плагин добавляют в `commonMain` (`core/network/`), ставят в `NetworkModule` на нужное место
и проверяют в `commonTest` через `mockClient`, в том числе порядок относительно повторов.

## Где лежат тесты

- **`shared/src/commonTest/kotlin`** — тесты общей логики. Их прогоняют обе цели:
  `./gradlew :shared:desktopTest` (чистая JVM) и `./gradlew :shared:testAndroidHostTest` (JVM
  Android-хоста). Ассерты — `kotlin.test`, сеть — `MockEngine`, платформы — фейки из
  `testing/`. Здесь нельзя опираться на JVM-классы (`java.time`, `java.util.UUID`, JUnit4).
- **`shared/src/androidHostTest/kotlin`** — только то, что требует Android-хоста: JUnit4,
  `java.io`/`java.time`/`javax.xml`, разбор ресурсов (`TranslationParityTest`), форматирование
  (`TimeFormatTest`), протокол хоста вью (`ViewHostStyleTest`, `ViewWrapperTest`), Android-части
  экранов и `ChatItems`/`ChatAutoScroll`/`ChatUiState`. Android-хост-JVM — не рантайм Android:
  `R` и resource-таблицы доступны (`isIncludeAndroidResources = true`), но фреймворк — нет.
- **`shared/src/desktopTest/kotlin`** — тесты только desktop-цели, например
  `ComposeResourcesSmokeTest`: Compose-ресурсы читаются на desktop-JVM и не читаются в
  Android-хост-тесте.
- **`androidApp/src/androidTest/java`** — инструментальные тесты на устройстве/эмуляторе (живой
  WebView); компилируются задачей `:androidApp:compileDevDebugAndroidTestKotlin`.

`:shared:testAndroidHostTest` запускает `commonTest` и `androidHostTest` вместе, `desktopTest` —
`commonTest` и `desktopTest`. CI гоняет оба набора.

## Правило для нового кода

**Новая возможность в уже перенесённом слое пишется по новым правилам.** Перенесённые слои —
`core/auth`, `core/network`, `core/files`, `core/realtime`, `core/push`, `core/share`,
`core/views` (протокол и CSP), `data/*`, `feature/chat` (чистые контроллеры). Их новая логика
идёт в `commonMain`, платформенное — через контракт `core/platform`, строки — через
`composeResources` и `UiText`. Не добавляйте в эти слои новые прямые зависимости от Android,
`okhttp`, `Retrofit`, `java.*` или `R`.

Экраны, `ViewModel` и навигация остаются в `androidMain` до фазы 4. Если из них нужна чистая
часть, она выносится в `commonMain` (можно в тот же пакет, чтобы не менять вызовы) и получает
тесты в `commonTest`. При переносе JVM-API заменяются общими (`kotlin.time.Instant`,
`kotlin.uuid.Uuid`, `kotlinx.datetime`), а тесты JUnit4 — на `kotlin.test`.

## Чек-лист ревью

- [ ] `./gradlew :shared:verifyCommonPurity` зелёный: в `commonMain` нет `android.*`, `java.*`,
      `javax.*`, `okhttp3.*`, `retrofit2.*`, `centrifugal`, `rustore`, `coil3`, `org.json`,
      `R`, `BuildConfig`; нет `java.time.Instant`.
- [ ] В коде `:shared` нет `R.string`/`R.plurals` и захардкоженных строк для человека.
- [ ] Новый контракт — в `core/platform`, KDoc со ссылкой на Android-реализацию; привязка в
      Metro (`@ContributesBinding` или `AndroidBindings`), фейк в `commonTest/testing`, тесты в
      `commonTest`; синглтон не держит `Activity`.
- [ ] Строка добавлена в оба `composeResources/values*/strings.xml`, `TranslationParityTest`
      проходит; модель/ViewModel отдаёт `UiText` (`Raw` — только внешний текст), разворот — на
      краю (`resolve()` в composable, `resolveText()` в suspend).
- [ ] HTTP-правки соблюдают порядок и семантику плагинов: повтор только для `GET`/`HEAD`,
      обновление токена однопоточное, заголовки без секретов в логе, тела не логируются,
      `FileClient` без auth/origin, пути с учётом слэша и кодирования сегментов; покрытие —
      `mockClient`.
- [ ] Тест лежит в правильном наборе: `commonTest` — общая логика, `androidHostTest` — только
      Android-хост, `desktopTest` — только desktop, `androidTest` — живое устройство.
- [ ] Сборки фазы проходят: `:shared:desktopTest`, `:shared:testAndroidHostTest`,
      `:androidApp:lintDevDebug`, `:androidApp:assembleDevDebug`,
      `:androidApp:assembleProdDebug`, `:androidApp:assembleProdRelease`; при смене публичных
      типов — компиляция `:androidApp:compileDevDebugAndroidTestKotlin`.
- [ ] Комментарии и `docs/` — по-русски, коммит — по-английски и по `CLAUDE.md` (тип, объект,
      дельта, ≤72 символа, без scope и `Co-Authored-By`).
