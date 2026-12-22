# Архитектура KMP: общий код и платформы

`:shared` разделён на `commonMain` — общий Compose-интерфейс, ViewModel-и, навигация, логика и
контракты платформ, — и платформенные наборы. `androidMain` содержит Android-реализации
контрактов и `actual`-реализации UI-возможностей; `desktopMain` — desktop-реализации и `actual`
для UI-возможностей. Есть ещё `jvmShared`: код, общий для JVM- и Android-цели
(`CentrifugeRealtimeTransport`). `androidApp` — тонкая Android-оболочка (Application, Activity,
флейворы, `BuildConfig`, ресурсы приложения, androidTest). `desktopApp` — тонкий JVM-модуль с
`main()`, который открывает окно с общим `AppHost.App()`. Цели iOS пока нет — она в фазе 6.

## Слои и направление зависимостей

```
androidApp            оболочка Android: Activity/Application, флейворы, BuildConfig, res, androidTest
desktopApp            оболочка desktop: main(), Window, NavigationEventDispatcherOwner
    │
    ▼
:shared androidMain   реализации core/platform, Android-транспорты (Centrifuge, пуши), CustomTabs,
    │                 WebView-хост вью, пикеры; actual для LocalAppLocale, PlatformViewHost,
    │                 rememberFilePicker/PhotoPicker/NotificationPermission/SaveGate
:shared desktopMain   постоянные реализации: каталоги и безопасность файлов, настройки, шифр на
    │                 файле ключа, файловый кэш и загрузки, браузер, внешние действия, опрос сети,
    │                 HTTP-движок, loopback OAuth, пикеры; заглушки push/вью; actual тех же
    │                 UI-возможностей
:shared jvmShared      Centrifuge-транспорт realtime; каталог подключён `kotlin.srcDir` к
    │                 androidMain и desktopMain и компилируется дважды (Kotlin не поддерживает
    │                 общий source set JVM+Android)
    ▼
:shared commonMain    Compose-экраны, ViewModel-и, навигация, AppHost/AppController/PlatformDeps,
                      тема, AgiIcons и компоненты, core/platform (контракты), core/network (Ktor),
                      core/auth, core/files, core/realtime, core/push, core/share, core/views
                      (протокол и CSP), core/ui/text (UiText), data/*, feature/*
```

Зависимости идут только сверху вниз. `commonMain` не знает ни об `androidMain`, ни об
`desktopMain`, ни о шеллах: вместо `Context`, `Intent`, `Uri`, `BuildConfig` и `R` он получает
платформенные возможности через интерфейсы `core/platform`/`core/files`/`core/share`, граф DI
(Metro, `AppScope`) и `CompositionLocal` из `AppHost.App()`, строки — через `composeResources` и
`UiText`. Внешние зависимости `commonMain` — только мультиплатформенные библиотеки:
`kotlinx.coroutines`, `kotlinx.serialization`, `kotlinx.datetime`, `kotlinx-io`, `okio`, `atomicfu`,
`ktor-client-core`, Compose Multiplatform (`runtime`, `foundation`, `animation`, `ui`, `material3`,
`components.resources`), JetBrains `lifecycle-*`, `navigation-compose`,
`navigationevent-compose`, `metro.runtime`, `metrox-viewmodel-compose`, Coil 3 (`coil-compose`,
`coil-network-ktor3`) и `com.mikepenz.markdown` (KMP-рендерер markdown).

## Платформенные возможности и правила UI

### Возможности, а не платформа

`PlatformCapabilities` (`core/platform/PlatformCapabilities.kt`) — часть `PlatformDeps`. Код
проверяет объявленную возможность, а не ОС: в экранах нет `isDesktop`/`isAndroid`. Android
объявляет все возможности включёнными (кроме `blurEffects` ниже Android 12 — там размытие
заменяется более широким пятном). Desktop объявляет:
`agentViews = false`, `inlineViews = false`, `push = false`, `photoCapture = false`,
`filePicker = true`, `shareSheet = false`, `appLink = false`, `clipboard = true`,
`browserAuth = true`, `blurEffects = true`. Поэтому на desktop скрыты вью-пространство (пункт
меню, маршруты и экраны вью, inline-карточки — от сводки вызова инструмента остаётся только она),
разрешения/настройки пушей и съёмка камерой; share-sheet заменяется копией в буфер; вход и
привязка через провайдера доступны — браузер открывается системный (`Desktop.browse`), а возврат
идёт на loopback `127.0.0.1` (подробнее ниже). Флаги меняются в одном месте —
`PlatformCapabilities.Desktop` и `AndroidPlatformDeps`; экраны трогать не нужно.

### `expect/actual` — только для `@Composable`-возможностей

Список закрытый: `LocalAppLocale` (`core/ui/locale/AppLanguage.kt`), `PlatformViewHost` и
`rememberPlatformViewAvailable` (`core/views/PlatformViewHost.kt`), `rememberFilePicker`,
`rememberPhotoPicker`, `rememberNotificationPermission`, `rememberSaveGate`
(`core/platform/PlatformPickers.kt`). Каждый `actual` лежит в файле `*.android.kt`/`*.desktop.kt`
в том же пакете в `androidMain`/`desktopMain`. Новая `expect`-функция вводится только если через
границу обязан пройти платформенный view или activity-result; остальное — интерфейс в
`core/platform` с реализацией в платформенном наборе и `CompositionLocal`-провайдером из графа:
`LocalAppConfig`, `LocalPlatformCapabilities`, `LocalTimeFormat`, `LocalMotionScale`,
`LocalBrowserLauncher`, `LocalExternalActions`, `LocalAppRecreate` (все раскладывает `AppHost.App()`).

### Экраны и общие компоненты

- **Никакого Android в экранах:** нет `LocalContext`, `LocalConfiguration`, `LocalActivity`,
  `Intent`, `Uri`, `Activity`, `androidx.activity.compose.BackHandler`, `R`/`BuildConfig`.
  Ссылки открываются через `LocalBrowserLauncher`, файлы и шаринг — через `LocalExternalActions`
  и `FileStore`, пикеры и разрешения — через `expect`-функции выше.
- **Системный «назад»** — только `AgiBackHandler(enabled, onBack)` из `core/ui/AgiBackHandler.kt`
  поверх `NavigationBackHandler` (navigationevent). У каждого вызова собственное состояние
  навигационного события; `enabled = false` не перехватывает back и не съедает его у обработчика
  ниже. На desktop `NavigationEventDispatcherOwner` создаёт `desktopApp/Main.kt` на корне окна.
- **Иконки** — только `AgiIcons` (`core/ui/icons/AgiIcons.kt`): Material Symbols Outlined 24px
  как `ImageVector`, пути перенесены без изменений. Библиотеку `material-icons-extended` и
  `androidx.compose.material.icons.*` экраны не импортируют; новая иконка добавляется сюда же, а
  для стрелок, отправки и `OpenInNew` ставится `autoMirror = true`. Источник — Material Symbols
  (`google/material-design-icons`), Apache License 2.0; см. KDoc объекта и `NOTICE`.
- **Язык** — `AppLanguage` + `LocalAppLocale`: `Provider(value)` оборачивает корень в `AppHost.App()`
  и перестраивает строки Compose Resources и `Locale.getDefault` для дат. Android `actual`
  сохраняет `LocaleManager` на 13+ и device-protected prefs + `attachBaseContext` на <13, а в
  композиции подменяет `LocalConfiguration` и `LocalContext` через `ContextWrapper`; desktop
  `actual` выставляет `Locale.setDefault` и пересоздаёт `content` через `key(value)`, возвращая
  системную локаль при выборе `System`.
- **Тема и пересоздание** — `AgiMateTheme` читает `LocalMotionScale`; после смены темы или языка
  до Android 13 экран зовёт `LocalAppRecreate`, на Android это `Activity.recreate()`, на desktop
  по умолчанию пустое действие.
- **Картинки и markdown** — Coil 3 (`AsyncImage`/`SubcomposeAsyncImage` поверх
  `coil-network-ktor3`) и `com.mikepenz.markdown.m3` (`MarkdownText`); это общие библиотеки,
  android-only артефактов (`coil-compose` Android, `multiplatform-markdown-renderer-android`)
  в зависимостях нет.
- **Размеры и раскладка** — по доступной ширине (`core/ui/WindowSize.kt`), а не по платформе;
  цвета, радиусы и длительности — из `AgimateTokens`/ролей темы, не из `if` по ОС.

### Desktop

`desktopMain` — постоянные реализации платформенных контрактов, а не временные заглушки:

- **Хранилища.** `DesktopPaths` задаёт каталоги ОС: macOS — `~/Library/Application Support/AgiMate`,
  `~/Library/Caches/AgiMate`, `~/Downloads/AgiMate`; Linux — `$XDG_DATA_HOME` (или
  `~/.local/share/agimate`), `$XDG_CACHE_HOME` (или `~/.cache/agimate`), `~/Downloads/AgiMate`;
  Windows — `%APPDATA%\AgiMate`, `%LOCALAPPDATA%\AgiMate\cache`, `~/Downloads/AgiMate`.
  `DesktopFileSecurity` — общий fail-closed слой: каталоги `0700`, файлы `0600` (на Windows — DACL
  только владельцу с наследованием `FILE_INHERIT`/`DIRECTORY_INHERIT`), владелец обязан совпадать с
  владельцем `user.home`, симлинки в управляемых каталогах отвергаются, права и владелец
  проверяются и при чтении; на POSIX файл читается без TOCTOU по `fileKey` (до и после открытия
  `NOFOLLOW_LINKS`), без `fileKey` чтение запрещено. Любая ошибка безопасности — отказ, а не тихое
  пустое значение. На этом слое построены `DesktopSettingsStore` (properties-файлы с теми же
  именами файлов и ключей, что на Android, атомарная запись через `.part`),
  `DesktopSecretCipher` (AES-256-GCM, ключ в файле `keysDir` создаётся эксклюзивно без перезаписи
  чужого) и `DesktopFileStore` (кэш вложений в `cacheDir` и сохранённые файлы в `downloadsDir` без
  перезаписи существующих; `clear()` стирает кэш и кэши Coil, сохранённое человеком в Downloads не
  трогает).
- **Платформа и ввод.** `DesktopCrypto`, `DesktopLocaleProvider` (`Locale.setDefault` и выбор в
  `SettingsStore`), `DesktopPlatformFormatters` (`java.time`), `DesktopBrowserLauncher`
  (`Desktop.browse`; dev-конфиг с `allowOriginOverride` открывает локальные `http://`, остальные —
  только `https`, адреса с редиректом на `agimate://` отклоняются), `DesktopExternalActions` (буфер обмена, открытие
  файлов в системном приложении по белому списку расширений и mime), `DesktopHttpEngine` (OkHttp,
  как на Android), `DesktopMotionScale`, `DesktopDeviceInfo`, `DesktopLogger`, `DesktopUploadSource`
  и `PlatformPickers.desktop.kt` (системный `JFileChooser`; камера и разрешение на уведомления —
  заглушки по флагам, `rememberSaveGate` сразу выполняет действие), `DesktopNetworkMonitor` (опрос
  сетевых интерфейсов с шагом 5 с и событие только на переходе «offline → online»),
  `DesktopAppVisibility` (обновляется окном по фокусу), `LocalAppLocale.desktop.kt`,
  `DesktopPlatformDeps` и `DesktopBindings`.
- **Realtime.** `CentrifugeRealtimeTransport` лежит в `shared/src/jvmShared/kotlin` и подключён
  через `kotlin.srcDir` к `androidMain` и `desktopMain`: Kotlin не поддерживает общий source set
  JVM+Android, поэтому каталог компилируется дважды. На Android и desktop это один и тот же
  транспорт.
- **Осознанные заглушки.** `DesktopPushTransport` и `DesktopNotificationPresenter` — пушей на
  desktop нет (`push = false`), пуши на desktop вне объёма. `PlatformViewHost.desktop.kt` — пустой
  `Box` и `rememberPlatformViewAvailable() = false`: движка вью на desktop нет (`agentViews = false`,
  `inlineViews = false`), выбор движка (CEF и т.п.) — отдельный дизайн. Это отсутствие функции,
  скрытое флагом `PlatformCapabilities`, а не «пока не готово».

#### Вход через провайдера на desktop: loopback

`PlatformCapabilities.Desktop.browserAuth = true`: вход и привязка через провайдера открывают
системный браузер и получают возврат на временный listener
`http://127.0.0.1:<эфемерный порт>/callback?state=…` (RFC 8252). `AppHost` собирается в
`desktopApp/Main.kt` как `AppHost(DesktopPlatformDeps(desktopAppConfig(BuildInfo.DEV,
BuildInfo.VERSION_NAME)))`. `desktopAppConfig` по умолчанию продакшн: `debug = false`,
`apiOrigin = https://api.agimate.io`, `siteOrigin = https://www.agimate.io`,
`allowOriginOverride = false`; dev-конфигурация с локальными `http://localhost:8000` и
`http://localhost:3000` включается только сборочным флагом `AGIMATE_DEV=1` или
`-PagimateDev=true` (`AGIMATE_DEV=1 ./gradlew :desktopApp:run`). `BuildInfo` (`VERSION_NAME`, `DEV`)
генерируется задачей `generateDesktopBuildInfo` из `agimateVersion` и этого флага на этапе
конфигурации; в рантайме переменная окружения не читается.

Контракт возврата — `OAuthRedirectConfig` (`core/auth/OAuthRedirectConfig.kt`):

- **Android** — `SchemeOAuthRedirectConfig`: фиксированный redirect URI (`agimate://auth` или App
  Link по `useAppLink`), `callbacks = emptyFlow()`, потому что колбэк приходит из ОС через
  `AppHost.onDeepLink`.
- **Desktop** — `LoopbackOAuthRedirectConfig`: на каждый круг поднимает listener только на
  `127.0.0.1` с эфемерным портом и случайным `state` (32 байта base64url), проверяет метод `GET`,
  `Host`, путь `/callback`, совпадение `state` и ровно один исход из `code`/`link_proof`/`error`,
  отдаёт URL колбэка в `callbacks` (`Flow<String>`) и закрывается. `AppController` подписан на
  `callbacks` и передаёт URL в `onRedirect`. Это осознанное упрощение дизайна §11: отдельный
  `OAuthCallbackReceiver` не вводится, его роль выполняет `OAuthRedirectConfig.callbacks`.

`AuthRepository` хранит verifier и `redirectUri` круга вместе и отправляет тот же `redirectUri`
(включая `?state=…`) в `POST /user/oauth2/native/token`: сервер сравнивает его с сохранённым
`redirect_to` точным равенством. `AuthRedirect.parse(url, allowLoopback)` распознаёт loopback-адрес
только при `allowLoopback = true` (значение приходит из
`redirectConfig.acceptsLoopbackRedirects`, то есть только на desktop) и строго проверяет схему
`http`, хост `127.0.0.1`, явный порт `1..65535`, путь `/callback`, отсутствие userinfo и fragment,
допустимые параметры без дублей; на Android такой intent мог бы прислать кто угодно. Привязка
(`ProviderLinking.begin`) открывает платформенный круг и потому suspend.

**Требование к бэкенду.** Чтобы провайдерский вход на desktop против `agimate-backend` завершился,
loopback-путь настраивается отдельным свойством `app.oauth.loopback-redirect-paths` (по умолчанию
`/callback` в `application.yaml`; в окружении, переопределяющем его через
`APP_OAUTH_LOOPBACK_REDIRECT_PATHS`, `/callback` нужно повторить). Loopback-адрес в
`app.oauth.native-redirect-urls` (и в `allowed-redirect-urls`) роняет старт бэкенда. Принимается
только `redirect_to` вида `http://127.0.0.1:<явный порт 1..65535><путь из списка>?state=<…>`: схема
`http`, хост ровно `127.0.0.1`, без userinfo и fragment, query — ровно один `state` длиной 16..128
из `[A-Za-z0-9._~-]` (без `code`/`error`/`link_proof`/`provider`). Ошибки провайдера и входа для
такого адреса бэкенд возвращает `302` на loopback с `error=…` (безопасный код или
`authentication_failed`) вместо JSON; для веба и Android остаётся прежний JSON. Против старого
бэкенда без loopback-поддержки provider-вход на desktop не завершится: динамический loopback не
признаётся нативным `redirect_to`, а ошибка остаётся JSON-страницей до таймаута listener'а
(10 минут); парольный вход, чат и файлы это не затрагивает.

#### Окно и упаковка

`desktopApp/Main.kt` открывает окно 480×900 с минимумом 360×600 и иконкой из
`src/main/resources/agimate.png` (ресурс всегда в jar). Фокус окна обновляет
`DesktopAppVisibility.visible` и вызывает `host.onAppResumed()` при возврате после потери фокуса;
первый фокус при старте — не возврат, поэтому `onAppResumed` на нём не вызывается.

`compose.desktop.application.nativeDistributions` настроены на DMG/MSI/DEB: `packageName = AgiMate`,
`bundleID = ru.agimate.chat`, `upgradeUuid` для MSI, `modules(...)` (TLS, prefs, naming, Unsafe
дополнительно к дефолтным Compose), иконки `.icns`/`.ico`/`.png`. Пакеты собираются только на
своей ОС: `./gradlew :desktopApp:packageDmg` (macOS), `:desktopApp:packageMsi` (Windows),
`:desktopApp:packageDeb` (Linux); быстрый образ без пакета — `./gradlew :desktopApp:createDistributable`.
Пакеты неподписанные и без нотаризации — подпись и нотаризация отдельная задача.

Версия одна на Android и desktop — `agimateVersion` в `gradle.properties` (semver `M.m.p`);
`settings.gradle.kts` проверяет её до настройки проектов (major/minor ≤ 255 — предел Windows MSI в
`validatePackageVersions()` Compose Desktop, patch ≤ 999 — разрядность формулы `versionCode`:
`major * 1_000_000 + minor * 1_000 + patch`). Android берёт из неё `versionName`/`versionCode`,
desktop — `packageVersion` и `BuildInfo.VERSION_NAME`. jpackage на macOS отклоняет app-version с
первым числом `0`, поэтому для macOS-пакета при `agimateVersion` вида `0.x.y` подставляется
`1.0.0`: CFBundle-версия и имя DMG будут `1.0.0`, а версия приложения, Android и `BuildInfo`
остаётся `0.x.y`; при версии `>= 1.0.0` значения совпадают.

## Чистота commonMain и `verifyCommonPurity`

В `commonMain` запрещены импорты `android.*`, `androidx.activity.*`, `androidx.browser.*`,
`androidx.webkit.*`, `androidx.compose.material.icons.*`, `java.*`, `javax.*`, `okhttp3.*`,
`retrofit2.*`, `io.github.centrifugal.*`, `ru.rustore.*`, `com.google.*`, `org.json.*`, а также
`R` и `BuildConfig`. `coil3.*` разрешён: Coil 3 — мультиплатформенная библиотека. Вместо JVM-API —
общие: `kotlin.time.Instant` (не `java.time.Instant`), `kotlin.uuid.Uuid` (не `java.util.UUID`),
`okio` для потоков и байтов, `kotlinx.datetime` для дат, `kotlinx.atomicfu` для синхронных
блокировок.

Тот же шаг ловит скрытые платформенные вызовы, которых не видно по импортам: запрещены
`System.currentTimeMillis()`, `LocalContext`, `LocalConfiguration`, `LocalActivity`,
`androidx.activity.compose.BackHandler` и `String.format(`. Скан идёт по представлению
исходника, где комментарии (включая вложенные блочные `/* /* */ */`) и содержимое обычных, raw-
и символьных литералов заменены пробелами с сохранением переводов строк: упоминание в KDoc или
`val msg = "LocalContext"` не срабатывает, а `Local/*x*/Context` не склеивается в запрещённый
токен. Выражения `${...}` в шаблонах строк остаются кодом и проверяются. `synchronized(lock)` не
запрещается строкой: в `commonMain` это `kotlinx.atomicfu.synchronized`, а не JVM-примитив.

Проверка запускается задачей:

```bash
./gradlew :shared:verifyCommonPurity
```

Она обходит `shared/src/commonMain/kotlin` и падает со списком «файл: строка: импорт/токен» для
каждого нарушения. Комментарии и строковые/символьные литералы из скана исключаются (выражения
`${...}` внутри шаблонов — нет). Регулярное выражение и список токенов живут в
`shared/build.gradle.kts`; CI выполняет задачу в том же шаге, что и тесты.

## Как добавить платформенный контракт

1. **Контракт** — в `shared/src/commonMain/kotlin/ru/agimate/mobile/core/platform/`. Интерфейс
   (при необходимости с чистыми функциями рядом) и KDoc: смысл, семантика ошибок и отсутствия
   значения, строка со ссылкой на реализации — «Временная Android-реализация — `ИмяКласса`» и
   «Desktop-реализация — `ИмяКласса`». В сигнатурах только общие типы: `String`, `ByteArray`,
   доменные модели, suspend-функции для ввода-вывода.
2. **Android-реализация** — в `shared/src/androidMain/kotlin/ru/agimate/mobile/core/platform/` (или
   в пакете своей подсистемы, как `core/network/AndroidNetworkMonitor`). Класс с
   `@Inject constructor(...)`, помеченный `@SingleIn(AppScope::class)` и
   `@ContributesBinding(AppScope::class)`. `Context` берётся через
   `@param:ApplicationContext private val context: Context`. Если у класса несколько супертипов,
   как у `AndroidAppVisibility`, привязка пишется явно `@Provides` в `AndroidBindings` с нужным
   типом. Долгоживущий синглтон не должен держать `Activity`; процессные входы (`Application`,
   `AppConfig`, класс основной активности) приходят через `AndroidPlatformDeps` и `AndroidBindings`.
3. **Desktop-реализация** — постоянная, в
   `shared/src/desktopMain/kotlin/ru/agimate/mobile/core/...`, по тем же правилам Metro
   (`@SingleIn(AppScope::class)` + `@ContributesBinding(AppScope::class)`). Если контракт есть, а
   возможности на desktop нет, реализация должна честно быть заглушкой, а экран — скрывать функцию
   по флагу `PlatformCapabilities.Desktop`, а не по `if (desktop)`. Код, общий для Android- и
   desktop-целей и зависящий от JVM-библиотек (как Centrifuge-транспорт), кладут в
   `shared/src/jvmShared/kotlin` — каталог подключён `kotlin.srcDir` к обеим целям.
4. **Фейк** — в `shared/src/commonTest/kotlin/ru/agimate/mobile/testing/Fakes.kt` (там уже лежат
   `InMemorySettingsStore`, `FakeSecretCipher`, `FakeCrypto`, `RecordingLogger`,
   `FakeLocaleProvider`, `MutableNetworkMonitor`, `FakeRealtimeTransport`, `FakeTokenStore`). Фейк
   повторяет контракт, включая имена файлов/ключей хранения и смысл «секрета нет».
5. **Тесты** — общая логика проверяется в `commonTest` с фейком; то, что проверяется только на
   Android-рантайме или связано с Android-хостом, остаётся в `androidHostTest`/`androidTest`.
6. **Проверка** — `:shared:compileKotlinDesktop`, `:shared:desktopTest`,
   `:shared:verifyCommonPurity`, `:desktopApp:compileKotlin`, затем сборка Android-цели; на macOS
   дополнительно `:desktopApp:createDistributable` или `:desktopApp:packageDmg`.

## Как добавить строку

Строки живут в ресурсах Compose Multiplatform:

- `shared/src/commonMain/composeResources/values/strings.xml` — английский, он же запасной для
  любой локали без своей папки;
- `shared/src/commonMain/composeResources/values-ru/strings.xml` — русский.

Ключ и его позиция должны совпадать в обоих файлах. Доступ идёт через сгенерированный пакет
`ru.agimate.mobile.shared.generated.resources` (`Res.string.<key>`), имя пакета задано
`packageOfResClass` в `shared/build.gradle.kts`. В общем и Android-коде `:shared` не используют
`R.string`/`R.plurals`; `app_name` остаётся исключением в `androidApp/src/main/res/values/`.
Шрифты IBM Plex лежат в `shared/src/commonMain/composeResources/font/`, `Type.kt` строит
`FontFamily` через `Font(Res.font.*)`; в `androidMain/res` остаётся только иконка уведомления
(`R.drawable.ic_notification` в `PushNotifier.kt`), к строкам это отношения не имеет.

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
JSON. Движок приходит через контракт `HttpEngine`: в `androidMain` это `OkHttpHttpEngine`, в
`desktopMain` — `DesktopHttpEngine` (оба поверх Ktor OkHttp), в тестах — `MockEngine` (`mockClient`
в `commonTest/core/network/TestHttp.kt`). Ошибки статуса `requestApi`/`requestApiContent`/
`requestRaw` превращают в `ApiException.of` с текстом сервера, обрывы — в `ApiException.Offline`.

Новый плагин добавляют в `commonMain` (`core/network/`), ставят в `NetworkModule` на нужное место
и проверяют в `commonTest` через `mockClient`, в том числе порядок относительно повторов.

## Где лежат тесты

- **`shared/src/commonTest/kotlin`** — тесты общей логики. Их прогоняют обе цели:
  `./gradlew :shared:desktopTest` (чистая JVM) и `./gradlew :shared:testAndroidHostTest` (JVM
  Android-хоста). Ассерты — `kotlin.test`, сеть — `MockEngine`, платформы — фейки из
  `testing/`. Здесь нельзя опираться на JVM-классы (`java.time`, `java.util.UUID`, JUnit4) и
  Android-хост.
- **`shared/src/androidHostTest/kotlin`** — только то, что требует Android-хоста: JUnit4,
  `java.io`/`javax.xml`, разбор ресурсов (`TranslationParityTest`), сборка обёртки вью
  (`ViewWrapperTest`). Android-хост-JVM — не рантайм Android: `R` и resource-таблицы доступны
  (`isIncludeAndroidResources = true`), но фреймворк — нет.
- **`shared/src/desktopTest/kotlin`** — тесты только desktop-цели, включая desktop-реализации
  (`DesktopPaths`, `DesktopFileSecurity`, `DesktopFileStore`, `DesktopSettingsStore`,
  `DesktopSecretCipher`, `DesktopPicker`, `DesktopNetworkMonitor`, `DesktopBrowserLauncher`,
  `LoopbackOAuthRedirectConfig`, `CentrifugeRealtimeTransport`, `DesktopUploadSource`) и
  `ComposeResourcesSmokeTest`: Compose-ресурсы читаются на desktop-JVM и не читаются в
  Android-хост-тесте.
- **`androidApp/src/androidTest/java`** — инструментальные тесты на устройстве/эмуляторе (живой
  WebView); компилируются задачей `:androidApp:compileDevDebugAndroidTestKotlin`.

`:shared:testAndroidHostTest` запускает `commonTest` и `androidHostTest` вместе, `desktopTest` —
`commonTest` и `desktopTest`. CI гоняет оба набора, `:desktopApp:compileKotlin` и
`:androidApp:compileDevDebugAndroidTestKotlin`.

## Правило для нового кода

**Новая возможность пишется по правилам `commonMain`.** Весь UI, ViewModel-и и навигация живут в
`commonMain`; `androidMain`/`desktopMain` — только платформенные реализации контрактов,
`actual`-возможности и оболочки. Новая логика идёт в `commonMain`, платформенное — через контракт
`core/platform`, строки — через `composeResources` и `UiText`. Не добавляйте в `commonMain` прямые
зависимости от Android, `okhttp`, `Retrofit`, `java.*`, `R`, `LocalContext`. Если экрану нужна
платформенная операция, сначала заведите контракт и реализуйте его в обеих платформах; если
функции на desktop нет — спрячьте её флагом `PlatformCapabilities`, а не проверкой ОС.

## Чек-лист ревью

- [ ] `./gradlew :shared:verifyCommonPurity` зелёный: в `commonMain` нет `android.*`,
      `androidx.activity.*`, `androidx.browser.*`, `androidx.webkit.*`,
      `androidx.compose.material.icons.*`, `java.*`, `javax.*`, `okhttp3.*`, `retrofit2.*`,
      `centrifugal`, `rustore`, `org.json`, `R`, `BuildConfig`, `LocalContext`,
      `LocalConfiguration`, `LocalActivity`, `System.currentTimeMillis()`, `String.format(`.
- [ ] В коде `:shared` нет `R.string`/`R.plurals` и захардкоженных строк для человека.
- [ ] Новый контракт — в `core/platform`, KDoc со ссылкой на Android- и desktop-реализации;
      привязка в Metro (`@ContributesBinding` или `AndroidBindings`/`DesktopBindings`), фейк в
      `commonTest/testing`, тесты в `commonTest`; синглтон не держит `Activity`. Новая
      `expect`-функция — только из закрытого списка UI-возможностей выше.
- [ ] Экран не использует `LocalContext`/`Intent`/`Uri`/`BackHandler` из `androidx.activity`,
      иконки — из `AgiIcons`, системный back — через `AgiBackHandler`, платформенная функция
      скрыта флагом `PlatformCapabilities`, а не проверкой ОС.
- [ ] Строка добавлена в оба `composeResources/values*/strings.xml`, `TranslationParityTest`
      проходит; модель/ViewModel отдаёт `UiText` (`Raw` — только внешний текст), разворот — на
      краю (`resolve()` в composable, `resolveText()` в suspend).
- [ ] HTTP-правки соблюдают порядок и семантику плагинов: повтор только для `GET`/`HEAD`,
      обновление токена однопоточное, заголовки без секретов в логе, тела не логируются,
      `FileClient` без auth/origin, пути с учётом слэша и кодирования сегментов; покрытие —
      `mockClient`.
- [ ] Тест лежит в правильном наборе: `commonTest` — общая логика, `androidHostTest` — только
      Android-хост, `desktopTest` — только desktop, `androidTest` — живое устройство.
- [ ] Проверки проходят: `:shared:verifyCommonPurity`, `:shared:compileKotlinDesktop`,
      `:shared:desktopTest`, `:shared:testAndroidHostTest`, `:desktopApp:compileKotlin`,
      `:androidApp:lintDevDebug`, `:androidApp:assembleDevDebug`,
      `:androidApp:assembleProdDebug`, `:androidApp:assembleProdRelease`,
      `:androidApp:compileDevDebugAndroidTestKotlin`; на macOS — `:desktopApp:createDistributable`
      и `:desktopApp:packageDmg`.
- [ ] Комментарии и `docs/` — по-русски, коммит — по-английски и по `CLAUDE.md` (тип, объект,
      дельта, ≤72 символа, без scope и `Co-Authored-By`).
