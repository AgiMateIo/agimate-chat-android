# Архитектура KMP: общий код и платформы

`:shared` разделён на `commonMain` — общий Compose-интерфейс, ViewModel-и, навигация, логика и
контракты платформ, — и платформенные наборы. `androidMain` содержит Android-реализации
контрактов и `actual`-реализации UI-возможностей; `desktopMain` — desktop-реализации и `actual`
для UI-возможностей; `iosMain` — постоянные iOS-реализации и `actual`-реализации UI-возможностей.
Есть ещё `jvmShared`: код, общий для JVM- и Android-цели (`CentrifugeRealtimeTransport`).
`androidApp` — тонкая Android-оболочка (Application, Activity, флейворы, `BuildConfig`, ресурсы
приложения, androidTest). `desktopApp` — тонкий JVM-модуль с `main()`, который открывает окно с
общим `AppHost.App()`. `iosApp` — Xcode-проект с тонкой SwiftUI-оболочкой над статическим
`Shared.framework` и Swift-мостом `centrifuge-swift`. Цели iOS (`iosArm64`, `iosSimulatorArm64`)
добавлены фазой 6 и работают в общем графе с Android и desktop.

## Слои и направление зависимостей

```
androidApp            оболочка Android: Activity/Application, флейворы, BuildConfig, res, androidTest
desktopApp            оболочка desktop: main(), Window, NavigationEventDispatcherOwner
iosApp                оболочка iOS: Xcode-проект, SwiftUI-шелл (iOSApp.swift, AppModel.swift,
    │                 ContentView.swift), Swift-мост SwiftCentrifugeRealtimeTransport над
    │                 centrifuge-swift 0.11.0, Info.plist.in → генерируемый Info.plist
    │
    ▼
:shared androidMain   реализации core/platform, Android-транспорты (Centrifuge, пуши), CustomTabs,
    │                 WebView-хост вью, пикеры; actual для LocalAppLocale, PlatformViewHost,
    │                 rememberFilePicker/PhotoPicker/NotificationPermission/SaveGate
:shared desktopMain   постоянные реализации: каталоги и безопасность файлов, настройки, шифр на
    │                 файле ключа, файловый кэш и загрузки, браузер, внешние действия, опрос сети,
    │                 HTTP-движок, loopback OAuth, пикеры; CEF-хост вью (DesktopCefRuntime,
    │                 DesktopSandboxBrowser, DesktopViewSession, DesktopViewSchemeHandler);
    │                 заглушки push; actual тех же UI-возможностей
:shared iosMain       постоянные реализации: NSUserDefaults-suite, Keychain и CommonCrypto, файлы в
    │                 кэше/Documents/Photos, пикеры, внешние действия, Darwin HTTP, ASWebAuthenticationSession
    │                 OAuth, WKWebView-хост вью, NWPathMonitor, форматтеры/локаль; заглушки push;
    │                 actual тех же UI-возможностей; генерируемый IosBuildInfo
:shared jvmShared      Centrifuge-транспорт realtime; каталог подключён `kotlin.srcDir` к
    │                 androidMain и desktopMain и компилируется дважды (Kotlin не поддерживает
    │                 общий source set JVM+Android)
    ▼
:shared commonMain    Compose-экраны, ViewModel-и, навигация, тема, AgiIcons и компоненты,
                      core/platform (контракты), core/network (Ktor), core/auth, core/files,
                      core/realtime, core/push, core/share, core/views (протокол и CSP),
                      core/ui/text (UiText), core/di (квалификаторы, CoroutinesModule,
                      AppViewModelFactory), data/* (включая data/session: SessionManager,
                      AppSession), feature/*
:shared app/          композиционный корень (пакет app в commonMain): AppHost, AppController,
                      PlatformDeps, AppGraph; AndroidBindings/DesktopBindings/IosBindings — в
                      одноимённых платформенных наборах
```

Границы пакетов внутри `commonMain` задаёт `verifyLayering` (таблица правил — в разделе «Границы
пакетов и `verifyLayering`»; источник истины — `shared/build.gradle.kts`): `design` не импортирует
внутренние пакеты; `core` не импортирует `data`, `feature`, `app` и `navigation` (направление
`core → design` к токенам разрешено); `data` — свой пакет, `core.network`,
`core.platform`, `core.ui.text` (`UiText`/`uiText`), `core.di` (`@ApplicationScope`),
`core.views` (`ViewExternalDomains`); `feature` — `core`, `data` и
собственный пакет (импорт между разными `feature.*` — только через allowlist); `app` и
`navigation` — композиционные корни без ограничений; циклы между пакетами запрещены.
`composeResources` в правилах не участвует: это сгенерированный пакет
`ru.agimate.mobile.shared.generated.resources`, а не внутренний `ru.agimate.mobile.<scope>`, поэтому
`data` импортирует его свободно. Композиционные корни — `app` (там
же `AppHost`, `AppController`, `PlatformDeps`, `AppGraph` и биндинги провайдеров `*Bindings` в
своих платформенных наборах) и `navigation`; `core.di` держит в `commonMain` квалификатор
`@ApplicationScope` (`CoroutinesModule.kt`), `CoroutinesModule` и `AppViewModelFactory`;
`@ApplicationContext` объявлен в `androidMain` (`core/di/ApplicationContext.kt`).

Осознанные исключения из этих правил записаны в `layeringAllowlist` (тоже в
`shared/build.gradle.kts`) с причиной на каждую запись; текущих записей четыре:
`core/realtime/RealtimeEvents.kt` и `core/push/PushSubscriptions.kt`/`PushHealth.kt` пока держат
DTO и оркестрацию из `data` (перенос `PushSubscriptions` в `data/push` отложен);
`data/session/SessionManager.kt` — координатор сессии, который использует `core.auth`,
`core.push` и `core.realtime` (исключение `data → core`). `SessionRow`/`SessionRowPreview` теперь
живут в `feature/chat`, `rememberViewLinkOpener` — в `core/ui`, и исключений для них нет.

`commonMain` не знает ни об `androidMain`, ни о `desktopMain`, ни об `iosMain`, ни о шеллах:
вместо `Context`, `Intent`, `Uri`, `BuildConfig` и `R` он получает платформенные возможности
через интерфейсы `core/platform`/`core/files`/`core/share`, граф DI (Metro, `AppScope`) и
`CompositionLocal` из `AppHost.App()`, строки — через `composeResources` и `UiText`. Внешние
зависимости `commonMain` — только мультиплатформенные библиотеки:
`kotlinx.coroutines`, `kotlinx.serialization`, `kotlinx.datetime`, `kotlinx-io`, `okio`, `atomicfu`,
`ktor-client-core`, Compose Multiplatform (`runtime`, `foundation`, `animation`, `ui`, `material3`,
`components.resources`), JetBrains `lifecycle-*`, `navigation-compose`,
`navigationevent-compose`, `metro.runtime`, `metrox-viewmodel-compose`, Coil 3 (`coil-compose`,
`coil-network-ktor3`) и `com.mikepenz.markdown` (KMP-рендерер markdown).

## Платформенные возможности и правила UI

### Возможности, а не платформа

`PlatformCapabilities` (`core/platform/PlatformCapabilities.kt`) — часть `PlatformDeps`. Код
проверяет объявленную возможность, а не ОС: в экранах нет `isDesktop`/`isAndroid`/`isIOS`. Android
объявляет все возможности включёнными (кроме `htmlPreview = false` — HTML-файл там открывает
система, — `blurEffects` ниже Android 12: там размытие заменяется более широким пятном, — и
`twoPane = false`: две колонки на широком окне есть только на desktop). Desktop объявляет:
`agentViews = true`, `inlineViews = true`, `htmlPreview = true`, `push = false`,
`photoCapture = false`,
`filePicker = true`, `shareSheet = false`, `appLink = false`, `clipboard = true`,
`browserAuth = true`, `blurEffects = true`, `twoPane = true`. Поэтому на desktop доступны
вью-пространство (пункт меню, маршруты и экраны вью), full-screen вью и inline-карточки в чате
(движок CEF внутри приложения — см. «Desktop» ниже; реализация и проверки — на временном probe
поверх production-компонентов, не в полном UI-потоке чата/навигации), а также HTML-предпросмотр
в той же песочнице (`htmlPreview = true`; живьём проверен на macOS arm64 в упакованном
приложении). Renderer sandbox ОС при
этом **не активен** — принятый риск, см. «Renderer sandbox — инвариант и принятый риск» и
`docs/roadmap.md`. На desktop скрыты также разрешения/настройки пушей и съёмка камерой;
share-sheet заменяется копией в буфер; вход и
привязка через провайдера доступны — браузер открывается системный (`Desktop.browse`), а возврат
идёт на loopback `127.0.0.1` (подробнее ниже). iOS объявляет:
`push = false`, `agentViews = true`, `inlineViews = true`, `htmlPreview = false`,
`photoCapture = true`,
`filePicker = true`, `shareSheet = true`, `clipboard = true`, `browserAuth = true`,
`appLink = false`, `blurEffects = true`, `twoPane = false`. Поэтому на iOS скрыты пуши,
universal links и встроенный HTML-предпросмотр (v1 без APNs, `appLink = false`; HTML-файл
открывает система); вью, камера (на устройстве; в симуляторе picker
возвращает `null`),
файлы и share-sheet доступны. Флаг `twoPane` включает двухпанельную раскладку на широком окне;
раскладку выбирает `MainGraph` через `isTwoPaneLayout()` (`core/ui/WindowSize.kt`), который
учитывает и ширину окна. Флаги меняются в одном месте — `PlatformCapabilities.Desktop`,
`PlatformCapabilities.Ios` и `*PlatformDeps`; экраны трогать не нужно.

### `expect/actual` — только для `@Composable`-возможностей

Список закрытый: `LocalAppLocale` (`core/ui/locale/AppLanguage.kt`), `PlatformViewHost` и
`rememberPlatformViewAvailable` (`core/views/PlatformViewHost.kt`), `PlatformHtmlPreview`
(`core/views/PlatformHtmlPreview.kt`), `rememberFilePicker`,
`rememberPhotoPicker`, `rememberNotificationPermission`, `rememberSaveGate`
(`core/platform/PlatformPickers.kt`). Каждый `actual` лежит в файле
`*.android.kt`/`*.desktop.kt`/`*.ios.kt` в том же пакете в
`androidMain`/`desktopMain`/`iosMain`. Новая `expect`-функция вводится только если через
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
  системную локаль при выборе `System`; iOS `actual` (`LocalAppLocale.ios.kt`) записывает
  выбранный тег в `AppleLanguages` стандартных `NSUserDefaults` и удаляет ключ для «как в
  системе», а Compose пересобирает через `key(value)`; системный тег запоминается до подмены.
  `IosLocaleProvider` хранит выбор в `agimate.language`/`language` и по той же причине всегда
  возвращает `choose() = false` (UIKit перерисует через `LocalAppLocale`).
- **Тема и пересоздание** — `AgiMateTheme` читает `LocalMotionScale`; после смены темы или языка
  до Android 13 экран зовёт `LocalAppRecreate`, на Android это `Activity.recreate()`, на desktop
  и iOS по умолчанию пустое действие (iOS перерисовывает Compose через `LocalAppLocale.Provider`).
- **Картинки и markdown** — Coil 3 (`AsyncImage`/`SubcomposeAsyncImage` поверх
  `coil-network-ktor3`) и `com.mikepenz.markdown.m3` (`MarkdownText`); это общие библиотеки,
  android-only артефактов (`coil-compose` Android, `multiplatform-markdown-renderer-android`)
  в зависимостях нет.
- **Размеры и раскладка** — по доступной ширине (`core/ui/WindowSize.kt`), а не по платформе;
  цвета, радиусы и длительности — из `AgimateTokens`/ролей темы, не из `if` по ОС. При
  `twoPane` и ширине окна от 840dp (`TWO_PANE_MIN_WIDTH_DP`) `MainGraph` показывает `WideShell`:
  слева `ContactsScreen` в собственном `ViewModelStore` шелла (очищается при выходе из
  `MainGraph`, поэтому смена аккаунта не оставляет агентов прошлой сессии), справа `NavHost` с
  теми же маршрутами продукта (`productDestinations`) и стартом `wide-empty`; панель переписок
  выезжает справа поверх правой колонки. Пока сообщение в полёте, раскладка не переключается
  (`resolveWideLayout`), иначе уничтожение `ChatViewModel` отменило бы отправку. Узкое окно и
  телефоны (`twoPane = false`) сохраняют прежний однопанельный `NavHost`.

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
  (`Desktop.browse`; `allowOriginOverride` на desktop открывает выбранный в настройках сервер,
  включая `http://` с предупреждением, остальные — только `https`, адреса с редиректом на
  `agimate://` отклоняются), `DesktopExternalActions` (буфер обмена, открытие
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
- **Вью (CEF).** Флаги `agentViews`/`inlineViews`/`htmlPreview` на desktop включены решением
  2026-12-24; renderer sandbox ОС не активен — принятый риск и обязательный пункт
  `docs/roadmap.md` (HTML-предпросмотр идёт на том же движке и под тем же риском).
  `PlatformViewHost.desktop.kt` — `actual` с `rememberPlatformViewAvailable() = true`:
  шаблон `host.html` читается общим `loadViewHostTemplate()`, движок берётся из
  `LocalDesktopCefRuntime`, сеанс создаётся в `LaunchedEffect` и освобождается в
  `DisposableEffect`; отсутствие движка, ошибка его инициализации или создания сеанса и падение
  renderer'а ровно один раз сообщаются в `onRendererGone`, экран показывает ошибку/повтор. Нижний
  слой песочницы — `DesktopSandboxBrowser`: изолированный `CefRequestContext` на браузер,
  per-browser `CefRequestHandler.getResourceRequestHandler(...).getResourceHandler(...)` для схемы
  `agimateview`, перехват навигации/сети по общим правилам, запрет JS-диалогов, popup'ов,
  скачиваний, файлового пикера, контекстного меню, внешних протоколов и BLOCK-настройки разрешений
  в `onAfterCreated` до первой загрузки, неперсистентный `root_cache_path` во временном каталоге
  процесса с очисткой при `shutdown()`, OSR через JOGL `GLCanvas` в `SwingPanel`. Поверх него
  работают тонкие сеансы: `DesktopViewSession` (обёртка, `iframe sandbox="allow-scripts"`, мост
  `CefMessageRouter` с `__agimateHostPost`/`__agimateHostReceive`, `ViewHostSession`) и
  HTML-предпросмотр — `PlatformHtmlPreview.desktop.kt` + `DesktopHtmlPreviewResponder` (см. ниже).
  `DesktopCefSurface` монтирует GLCanvas только после
  `onAfterCreated` (`ready`), иначе первый `paint` до завершения создания в JCEF 152 запускает
  второй нативный браузер. Interop-компонент лежит выше Compose-полотна и фактически не
  обрезается предками: Compose 1.13 вычисляет `clipBounds` по ближайшим обрезающим предкам
  (вьюпорт `LazyColumn`, рамка карточки) и сжимает AWT-группу, но heavyweight JOGL-канвас CEF
  рисует полные необрезанные границы (живая проверка ниже: прокрученная карточка закрывала
  шапку); оверлеи, меню, попапы и диалоги рисуются на том же полотне под канвасом и не получают
  клики. Поэтому `DesktopCefSurface` при `LocalViewSurfaceHidden` переводит `SwingPanel` в нулевой размер
  (AWT-группа снимается с отрисовки и из hit-testing, а тот же holder/сеанс переиспользуется при
  показе; перемонтировать `SwingPanel` с тем же AWT-компонентом нельзя), а `ChatScreen` скрывает
  инлайн-вью, когда карточка не целиком во вьюпорте (`isItemFullyVisible` по
  `LazyListLayoutInfo` с учётом `contentPadding` и служебной строки «печатает…») или открыт
  внутриоконный оверлей — ящик, просмотрщик, диалог переименования и любое меню
  (`ViewSurfaceOverlayTracker`/`TrackViewSurfaceOverlay`); открытый в чате HTML-предпросмотр
  тоже входит в `overlayActive` и скрывает инлайн-канвасы под собой. Скрытие сжимает живой
  вьюпорт страницы до 0×0 (reflow —
  осознанная цена механизма), поэтому `size-changed` во время скрытия отбрасываются в
  desktop-хосте (`PlatformViewHost.desktop` не форвардит `onResize`, пока
  `LocalViewSurfaceHidden == true`), а сырая запрошенная высота в `InlineViewCard` сохраняется
  сама собой; Android/iOS `LocalViewSurfaceHidden` не читают, их поведение не меняется. Высота
  содержимого инлайн-карточки дополнительно ограничивается фактической высотой вьюпорта
  `LazyColumn` (`viewportEndOffset - viewportStartOffset` из `layoutInfo` минус
  `beforeContentPadding`/`afterContentPadding`, зазор элемента списка и измеренный заголовок;
  `inlineViewContentMaxHeightDp`/`clampInlineViewHeight`), а не
  только 70% окна: иначе карточка выше вьюпорта никогда не стала бы полностью видимой и её
  канвас оставался бы скрытым навсегда (пустая карточка). Ограничение пересчитывается при
  изменении размера окна и появлении/скрытии баннера обрыва связи, а минимум 320 dp опускается до
  доступного места. Сеанс не создаётся, пока поверхность скрыта при создании, а
  `DesktopSandboxBrowser.start` откладывает загрузку URL до `onAfterCreated` и первого показа
  (`notifySurfaceShown`), поэтому скрытие между созданием и `ready` не загружает документ в 0×0;
  `DesktopCefSurface` до первого показа не монтирует `SwingPanel` нулевым.
  На fade-переходах навигации (contacts↔chat) уходящий `ChatScreen` скрывает поверхности через
  `viewSurfaceHiddenByTransition()` (`targetState == PostExit`); входящий экран — цель перехода и
  грузится сразу. `DesktopViewSchemeHandler` — адаптер общего
  `ViewHostDocumentResponder`; `allowedDesktopViewMessage` пропускает только главный фрейм с
  точным origin `agimateview://views` и строковое тело, а `parseViewBridgeEnvelope` проверяет
  токен до разбора типа сообщения. Принятые запросы `CefMessageRouter.onQuery` переносятся на
  EDT через `DesktopQueryDispatcher` (на Windows/Linux CEF UI-поток не совпадает с EDT, а
  состояние `ViewHostSession` живёт на UI-потоке): `onQuery` сразу возвращает `true` и не ждёт
  EDT, отказ по release/фрейму/origin по-прежнему приходит немедленно, а release перепроверяется
  атомарно внутри задачи на EDT. Общие части в
  `commonMain`: `ViewHostAddress`/`viewWrapperCsp`, `ViewHostDocumentResponder`, `ViewHostSession`
  (протокол, вызовы, доставка данных инлайн-вызова и порядок ответов на ссылки; контракт
  потоковой принадлежности — один UI-поток платформы),
  `ViewSandboxPolicy` (`ViewNavigationRule` используют iOS и desktop; `decideViewResourceRequest`
  применяет только desktop в перехвате подресурсов, iOS ограничивает сеть CSP),
  `ViewBridgeCodec`; их используют iOS и desktop, а Android делит `ViewHostSession` и
  `viewWrapperCsp`. **Исключение
  Android:** он оставляет собственный WebView-адаптер с фиксированным origin
  `https://appassets.androidplatform.net` и перехватом, жёстко привязанным к WebView, и не
  делегирует навигацию/сетевую политику общим `ViewNavigationRule`/`decideViewResourceRequest`
  (отличие зафиксировано здесь; новые платформы обязаны использовать общие политики, а не заводить
  третью копию). `DesktopCefRuntime` владеет единственным `CefApp`: инициализация ленивая (первый
  `app()`), с `setSkipInstallation(true)` на распакованном бандле, отключёнными background
  networking/spellcheck/autofill/component updates/DevTools и регистрацией схемы в
  `onRegisterCustomSchemes`; `shutdown()` идемпотентен и чистит временный кэш. Аргументы
  Chromium (`DesktopCefRuntime.CEF_ARGS`) проверяются fail-closed: `--no-sandbox`,
  `--disable-gpu-sandbox` и `--single-process` запрещены (`sandboxArgumentsFailure`), и при
  нарушении `app()` возвращает ошибку, не поднимая движок; обходного `--no-sandbox` нет ни на
  одной платформе. Публичный API `DesktopCefRuntime` не содержит типов JCEF; `:desktopApp` знает
  только `create`/`shutdown` и `LocalDesktopCefRuntime`.
- **HTML-предпросмотр.** `htmlPreview = true` только на desktop (`PlatformCapabilities.Desktop`);
  на Android и iOS `false` — там HTML-файл по-прежнему открывает система. Точка входа —
  `expect fun PlatformHtmlPreview(file, background, modifier, onFailed)` в
  `core/views/PlatformHtmlPreview.kt`; desktop-`actual` (`PlatformHtmlPreview.desktop.kt`) берёт
  `LocalDesktopCefRuntime`, создаёт `DesktopSandboxBrowser` с `scheme = ViewHostAddress.SCHEME`,
  `host = "preview"`, `policy = ViewCsp.policy(null)` и
  `navigation = ViewNavigationRule(ownHost = "preview", allowExternalLinks = false)`, стартует
  `agimateview://preview/document.html` и рисует его через `DesktopCefSurface`. Обёртки,
  `CefMessageRouter`, моста, внедрённых скриптов и `LocalViewSurfaceHidden` в хосте нет: это один
  документ — сам файл пользователя. При отсутствии движка, ошибке инициализации/создания
  браузера или падении renderer'а ровно один раз вызывается `onFailed` (не из композиции; из
  потока CEF — на UI-поток); пока браузера нет, рисуется фон темы. Одноразовую выдачу держит
  `DesktopHtmlPreviewResponder`: только `GET` на точный `agimateview://preview/document.html`,
  файл проверяется fail-closed (обычный, не симлинк, `.html`/`.htm`/`.xhtml`); отсутствующий
  или неподходящий файл выдачу не расходует; `release()` обнуляет источник и закрывает выдачу
  навсегда. `Content-Type` — `application/xhtml+xml` для `.xhtml`, иначе `text/html`, без
  charset (кодировку определяет сам документ), CSP — строгий `ViewCsp.policy(null).header`.
  Сеть для URL-запросов, навигация, `file://`, диалоги, popup'ы, скачивания, файловый пикер и
  разрешения отключены тем же `DesktopSandboxBrowser`; инлайн-скрипты и стили самого файла
  работают. Относительные локальные ресурсы рядом с файлом не подгружаются: в кэше только сам
  файл. «Открыть в браузере» — явная кнопка `HtmlPreviewOverlay`:
  `ExternalActions.openHtmlInBrowser` по умолчанию `false` (Android/iOS не трогаются),
  `DesktopExternalActions` переопределяет и перед
  `Desktop.browse` проверяет fail-closed, что файл — обычный не-симлинк без execute-бита с
  расширением `.html`/`.htm`/`.xhtml`, канонический путь внутри `DesktopPaths.cacheDir` без
  симлинков в предках. Загрузка в кэш с повтором на протухшую подпись и состояние
  (`HtmlPreviewState`) остаются в существующих `FilesViewModel`/`ChatFileActionsController`;
  общие `isHtmlFile` и `HtmlPreviewOverlay` живут в `commonMain`. HTML-MIME без HTML-расширения в
  имени (`text/html` у `index.php` или файла без имени) desktop кэширует как `.html` (`.xhtml`
  для `application/xhtml+xml`), чтобы ответчик и guard «Открыть в браузере» проверяли тот же тип;
  неподходящий файл на входе хоста сразу даёт `onFailed` с повтором, а не пустой `403`.
- **Осознанные заглушки.** `DesktopPushTransport` и `DesktopNotificationPresenter` — пушей на
  desktop нет (`push = false`), пуши на desktop вне объёма. Это отсутствие функции, скрытое
  флагом `PlatformCapabilities`, а не «пока не готово».

#### Вход через провайдера на desktop: loopback

`PlatformCapabilities.Desktop.browserAuth = true`: вход и привязка через провайдера открывают
системный браузер и получают возврат на временный listener
`http://127.0.0.1:<эфемерный порт>/callback?state=…` (RFC 8252). `AppHost` собирается в
`desktopApp/Main.kt` как `AppHost(DesktopPlatformDeps(desktopAppConfig(BuildInfo.DEV,
BuildInfo.VERSION_NAME)))`. `desktopAppConfig` по умолчанию продакшн: `debug = false`,
`apiOrigin = https://api.agimate.io`, `siteOrigin = https://www.agimate.io`,
`allowOriginOverride = true` — адрес сервера меняется в настройках в любом desktop-билде
(self-hosted установка; `http://` разрешён с предупреждением под полем); dev-конфигурация с
локальными `http://localhost:8000` и `http://localhost:3000` включается только сборочным флагом
`AGIMATE_DEV=1` или `-PagimateDev=true` (`AGIMATE_DEV=1 ./gradlew :desktopApp:run`). `BuildInfo` (`VERSION_NAME`, `DEV`)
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
- **iOS** — `IosSchemeOAuthRedirectConfig` делегирует `IosOAuthCoordinator`: фиксированный
  redirect URI `agimate://auth`, `callbacks` (`Flow<String>`) получает URL из completion'а текущей
  `ASWebAuthenticationSession` (а не из `onOpenURL`/`onDeepLink`), `acceptsLoopbackRedirects =
  false`; круг защищён сверкой идентичности, чтобы stale-колбэк прошлого круга не завершил новый.
  `appLink = false`. Подробнее — в разделе iOS.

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

`desktopApp/Main.kt` открывает окно 1100×760 (выше порога 840dp — сразу две колонки) с
минимумом 360×600 и иконкой из
`src/main/resources/agimate.png` (ресурс всегда в jar). Фокус окна обновляет
`DesktopAppVisibility.visible` и вызывает `host.onAppResumed()` при возврате после потери фокуса;
первый фокус при старте — не возврат, поэтому `onAppResumed` на нём не вызывается.

`compose.desktop.application.nativeDistributions` настроены на DMG/MSI/DEB: `packageName = AgiMate`,
`bundleID = ru.agimate.chat`, `upgradeUuid` для MSI, `modules(...)` (TLS, prefs, naming, Unsafe
дополнительно к дефолтным Compose), иконки `.icns`/`.ico`/`.png`. Пакеты собираются только на
своей ОС: `./gradlew :desktopApp:packageDmg` (macOS), `:desktopApp:packageMsi` (Windows),
`:desktopApp:packageDeb` (Linux); быстрый образ без пакета — `./gradlew :desktopApp:createDistributable`.
Пакеты неподписанные и без нотаризации — подпись и нотаризация отдельная задача.

**Бандл CEF в установщике.** Задача `:desktopApp:extractCefBundle` (`CefBundleExtractor`)
распаковывает `.tar.gz` из нативного артефакта `me.friwi:jcef-natives-<платформа>` выбранного по
ОС/архитектуре сборки (macOS arm64/x64, Windows x64, Linux x64; других нет — ошибка конфигурации)
в `build/cefAppResources/common/cef`, проверяет `build_meta.json` на совпадение `release_tag` с
`jcefNativesTag` и `platform`, создаёт `install.lock` и сохраняет биты исполнения. Compose кладёт
`common/*` в ресурсы приложения; в `.app` это единый `installDir`
`AgiMate.app/Contents/app/resources/cef` (framework, helper'ы `jcef Helper*.app`, `libjcef.dylib`,
`build_meta.json`, `install.lock`). `CefInitializer` строит от этого каталога
`--framework-dir-path`/`--browser-subprocess-path`, поэтому бандл остаётся единым каталогом; для
будущей подписи macOS `Contents/Frameworks` — отдельное решение (собственная инициализация
`CefApp` с явными путями), а не перенос файлов вслепую. Компиляция jpackage-копии ресурсов теряет
`+x` у helper'ов (Chromium падает с launch failed), поэтому хук `restoreExecutableBits` после
`createDistributableImpl`/`createReleaseDistributableImpl` зеркалирует права из распакованного
бандла в app image. Нативный jar исключён из `runtimeClasspath` `:desktopApp` — иначе ~140 МБ
tar.gz дублируются рядом с распакованным бандлом; `DesktopCefRuntime` вызывает
`CefAppBuilder.setSkipInstallation(true)`, работает с read-only ресурсами и ничего не скачивает в
сеть. `jvmArgs` дополнены платформенными `--add-opens`/`--add-exports` для JCEF/JOGL
(`sun.lwawt*` на macOS, `sun.awt.windows` на Windows, `sun.awt.X11` на Linux, плюс `java.desktop`
/`java.base` для OSR); модули runtime-образа проверяются на упакованном приложении. Временный
`root_cache_path` Chromium живёт в отдельном каталоге процесса и удаляется в
`DesktopCefRuntime.shutdown()`; если `shutdown()` пришёл во время первой инициализации, её ветка
`stopAfterInit` сама гасит частично поднятый CEF и чистит каталог. Вне EDT `shutdown()` ждёт
очистки, а на EDT (например, `Cmd+Q`) не блокирует поток: `Main.kt` дожидается `awaitShutdown()`
в отдельном не-daemon потоке и только потом вызывает `exitProcess(0)` — EDT остаётся свободным,
чтобы `invokeAndWait` инициализации не завис. `Cmd+Q`/AppleScript `quit` на macOS перехватываются
в штатный `exitApplication` (см. ниже), поэтому очистка выполняется и при этих способах выхода.

**Лицензии в поставке.** `desktopApp/licenses/CEF-LICENSE.txt` (BSD-тексты CEF/JCEF и Chromium) и
`desktopApp/licenses/THIRD-PARTY-NOTICES.txt` (Apache-2.0 `jcefmaven`, уведомления JOGL/GlueGen из
бандла) задача `syncAppLicenses` кладёт в ресурсы приложения `resources/licenses`; «О программе» в
приложении пока нет, поэтому источник правды — эти файлы (на macOS
`AgiMate.app/Contents/app/resources/licenses`). Бандл также сохраняет свои `LICENSE.txt`,
`jogl.LICENSE.txt`, `gluegen.LICENSE.txt` в `resources/cef/`.

**Платформы и системные зависимости.** macOS: DMG неподписанный, локальный запуск на машине сборки
обязателен; замер на macOS arm64 (1.1.4) — DMG 244,6 МБ (+156 МБ к базовым 77 МБ), app image
476 MiB (+330 МБ к базовым 146 МБ). Холодный старт до окна без открытия вью: 2,5 с онлайн и
0,97 с повторный; на
read-only DMG офлайн — 4,4 с первый запуск и 0,9 с повторный (для сравнения спайк базовой сборки
1,94 с); CEF инициализируется только при первом открытии вью (до этого нет ни helper-процессов,
ни временного `agimate-cef-*`). Read-only DMG офлайн, ленивая инициализация, реальный список вью и
открытие вью `ui://time/settings` из упакованного приложения проверены на macOS arm64.
**Windows
x64** (MSI с DLL/helper'ами из бандла, запуск без сети и WebView2, `sun.awt.windows`, GUI-чек-лист)
и **Linux x64** (DEB, бит исполнения helper'ов, `sun.awt.X11`, софтверный GL/JOGL, GUI-чек-лист) в
этой среде **NOT VERIFIED — блокеры приёмки**, а не «пройдено». JDK 25 `jpackage` для DEB сам
вычисляет `Depends` через `ldd` + `dpkg -S` по всем ELF образа приложения, включая `libcef.so` и
helper'ы; пакеты для библиотек, которые Chromium загружает через `dlopen`, можно добавить свойством
`-PagimateDebExtraDepends="pkg1,pkg2"` (comma-separated; передаётся в `jpackage` двумя
аргументами `--linux-package-deps pkg1,pkg2`). На
Linux это не проверялось; сборке DEB нужны `dpkg`, `dpkg-deb`, `fakeroot` и `ldd` на машине сборки.

**Живая проверка macOS и известные ограничения.** На macOS arm64 (1.1.4) на упакованном
приложении (production `MainKt`) проверены: запуск с read-only DMG офлайн, ленивая инициализация
CEF (до открытия вью нет helper-процессов и временного `agimate-cef-*`), реальный список вью и
открытие вью «Время» (`ui://time/settings`) с полной отрисовкой, а также закрытие окна, `Cmd+Q`
и AppleScript `quit` — exit 0 за ~0,4–1,0 с с удалением кэша и без helper-процессов. Остальной
чек-лист проверялся временными probe'ами (в коммит не входят, `mainClass` временно подменялся,
файлы и скрипты удалены): Compose-probe поверх production `PlatformViewHost`/
`DesktopViewSession`/`host.html` с тестовой страницей проверил инлайн-вью в `LazyColumn` и
полноэкранную вью (переход закрывает старый сеанс и создаёт новый), тул `tools/call`,
`ui/initialize`/`ping`/`ui/open-link`, `tool-input`/`tool-result`, resize (ширина канваса
872→752, страница получает `resize`), скролл `LazyColumn` и колесо над вью, HiDPI
(`devicePixelRatio=2`, CSS px = AWT point), фокус, латинский ввод, Backspace и стрелки,
CSP-запрет сети и разрешённый `https`-origin, alert/confirm/prompt, popup, download, файловый
пикер, недоступность токена обёртки из iframe и отказ прямого вызова моста, `onRendererGone`
ровно один раз при отсутствии/ошибке движка и при убитом renderer'е; отдельный внутренний probe
поверх production `DesktopSandboxBrowser`/`ViewHostDocumentResponder`/`CefMessageRouter` проверил
`403` после release и одноразовую выдачу, `onQuery` на AppKit Thread с `isMain`/url и доставкой
onSuccess/onFailure, BLOCK-разрешения камеры/микрофона/геолокации/уведомлений/буфера, отсутствие
данных вью в кэше Chromium и изоляцию контекстов. Полный чек-лист через штатный UI-поток
(инлайн-карточка и тулы из реальной переписки) не прогонялся. **Не пройдено на macOS:** ввод
не-ASCII символов (кириллицы) в поле вью не доходит до страницы — JCEF 17e805a в
`CefBrowser_N.cpp` на macOS маппит `keyChar` через `GetMacKeyCodeFromChar` и отбрасывает `-1`
для не-ASCII; латиница/Backspace/стрелки работают. Это ограничение закреплённой сборки JCEF,
исправление — обновление JCEF отдельным релизным шагом (см. результат спайка). Синтетический
`Cmd+A` в probe не сработал как выделение (реальные шорткаты не проверены). Выход на macOS
исправлен в Task 7: `DesktopCefRuntime` получает `onBeforeTerminate`, который для `Cmd+Q`
(JCEF-перехват в обход AWT) возвращает `true` и направляет выход в Compose `exitApplication`, а
`Desktop QuitHandler` делает то же для AppleScript `quit` с `cancelQuit()` (AppleScript получает
`-128 User canceled`, потому что системный quit отменяется до штатного выхода). Причина прежнего
зависания `Cmd+Q` была двойной: JCEF звал `onBeforeTerminate` и без перехвата гасил CEF на EDT, а
первый `paint` GLCanvas до `onAfterCreated` в закреплённом JCEF 152 иногда создавал второй
нативный браузер, который не закрывался и мешал `CefApp.dispose()` завершиться;
`DesktopCefSurface` теперь монтирует канвас только после `ready` (`onAfterCreated`), и
стресс-прогон `Cmd+Q` с открытой вью проходит без дублей и хвостов.

**Task 9: heavyweight-поверхности и renderer sandbox (macOS arm64, 2026-12-24).** Временный
Compose-probe на базе production `PlatformViewHost`/`DesktopCefSurface`/`InlineViewCard`
(упакованный app image, окно 940×692 pt, density 2, шапка и нижняя панель фиксированы,
`LazyColumn` с карточкой, страница-маркер `#ff00ff`; probe и его код удалены до коммита, полные
скриншоты и логи зафиксированы в отчёте Task 9):

- **Обрезка до фикса.** Compose 1.13 не спасает: при прокрутке карточки (частично `card@-300`
  и почти полностью `card@-788` за вьюпортом) пиксели шапки — `#FF00FF` (канвас поверх шапки),
  хотя `LazyListLayoutInfo` и `clipBounds` считают карточку частично/полностью скрытой. JOGL
  `GLCanvas` рисует полные необрезанные границы своей AWT-группы.
- **Оверлеи до фикса.** `SessionsDrawer`, `ImageViewer`, `RenameDialog` (`AlertDialog`) и
  `DropdownMenu` рисуются под канвасом: пиксели внутри карточки — `#FF00FF`; клики по ним уходят
  в страницу (события `mousedown`), ящик/просмотрщик/диалог не закрываются, пункт меню не
  срабатывает (`menuClicks=0`).
- **После фикса.** Частично прокрученная карточка оставляет шапку `#FF0000`/`#FFFDFD`, на месте
  скрытого канваса фон-заглушка `#05AA02`; ящик/просмотрщик/диалог/меню полностью видны
  (`#FFFFFF`/`#000000`, scrim над скрытой карточкой `#027702`/`#004400`), клик по scrim/центру
  просмотрщика/пункту меню закрывает оверлей (`DRAWER_CLOSED_BY_SCRIM=true`,
  `VIEWER_CLOSED_BY_TAP=true`, `DIALOG_CLOSED_BY_SCRIM=true`, `MENU_CLOSED_BY_ITEM=true`,
  `menuClicks=1`). Скрытый канвас не ловит клик (`HIDDEN_CLICK_REACHED_PAGE=false`) и не получает
  клавиатуру при открытом диалоге (`PAGE_GOT_KEYS_WHILE_DIALOG=false`).
- **Скрытие/показ без потери сеанса.** По сохранённому `probe.log`: страница загрузилась один раз
  (`CALL tag=loaded loaded=1`), после скрытия и показа канвас снова `#FF00FF`, ввод в `<input>`
  до скрытия дал `ab`, после показа — `abcd` (ключи `c`,`d` дошли до той же страницы, второго
  `loaded`/перезагрузки не было; rect карточки не изменился). Строки консольного лога probe про
  `SURFACE resized`/`dispose` в сохранённый `probe.log` не входят и здесь не цитируются.
- **Renderer sandbox.** Во время открытой вью `ps -axo pid,command | grep "jcef Helper"` показал
  все helper-процессы с `--no-sandbox`: renderer (`--type=renderer --no-sandbox`), GPU
  (`--type=gpu-process --no-sandbox`), utility network/storage (`--type=utility ... --no-sandbox`).
  Причина — upstream JCEF 152 (`Context::Initialize` жёстко выставляет `settings.no_sandbox =
  true`); наши `CEF_ARGS` не содержат запрещённых флагов, но это не включает песочницу. Все пять
  helper-приложений в бандле подписаны jcefbuild (`codesign -dv`: `flags=0x10000(runtime)`,
  `TeamIdentifier=LJMR2TQRB5`; entitlements включают JIT/unsigned executable memory и
  отключённую library validation), но подпись хелперов не заменяет Chromium sandbox. Итог:
  renderer sandbox на macOS **NOT ACTIVE** — известный принятый риск (решение 2026-12-24,
  `docs/roadmap.md`); Linux/Windows — **NOT VERIFIED**. Флаги
  `PlatformCapabilities.Desktop.agentViews`/`inlineViews` включены; probe работал с
  production-компонентами напрямую.
- **Probe — harness, а не полный UI-поток.** Все живые проверки Task 9 (обрезка, оверлеи,
  скрытие/показ, размер, fade) — временный Compose-probe поверх production-компонентов
  (`PlatformViewHost`/`DesktopCefSurface`/`InlineViewCard`, `ViewSurfaceVisibility.kt`), а не
  реальный `ChatScreen` с живой перепиской, меню и навигацией. Проводка `ChatScreen`/меню/маршрута
  закрыта код-ревью, pure-тестами и тем, что используются те же предикаты/трекер/провайдер.
- **Fix round (2026-12-24, повторный probe, логи в отчёте Task 9):** `size-changed` во время
  скрытия (страница шлёт 100 при `innerHeight < 200`) не меняет высоту карточки — `cardH=544`
  до скрытия, в скрытии и после показа, скрытая область `#05AA02`, после показа `#FF00FF`.
  Карточка, **созданная скрытой**, при показе загружается и рисуется (`loaded=0` в скрытии,
  `loaded=1`, `cardH=544`, `#FF00FF` после показа). На fade-переходе уходящий чат скрыт:
  `hidden=true current=Visible target=PostExit`, середина fade — `magenta=0.000` (кадр
  `#797A79`/`topLeft=#075407`), затем `OTHER` (`#FEFFFD`); при возврате входящий чат грузится
  заново и после перехода показывает `#FF00FF` (`magenta=0.997`).

**Финальное ревью ветки (2026-12-24).** Исправлены находки ревью: высота инлайн-карточки
ограничивается доступной высотой вьюпорта `LazyColumn` (без `contentPadding`, зазора элемента и
заголовка) и пересчитывается при resize/баннере; принятые запросы `CefMessageRouter.onQuery`
переносятся на EDT (`DesktopQueryDispatcher`), rejected/foreign по-прежнему отказывают сразу;
`DesktopSandboxBrowser` освобождает частично созданные нативный клиент/контекст/браузер, если
конструктор бросил; `DesktopCefRuntime` отслеживает `initInProgress`/`termination` и
`awaitShutdown()`, а `Main.kt` дожидается очистки перед `exitProcess(0)` даже при shutdown на EDT;
в README/документации сетевой контракт уточнён до URL-запросов (WebRTC/DNS-prefetch — остаточные
каналы в `docs/roadmap.md`), а tar-харденинг `CefBundleExtractor` и `$TMPDIR` внесены в блокеры
приёмки Windows/Linux. Юнит-тесты (включая `DesktopQueryDispatcherTest`, `InlineViewsTest`,
`ViewSurfaceVisibilityTest`, `DesktopCefRuntimeTest`) зелёные; живой macOS-прогон клампа
вьюпорта в этой волне **не выполнен** — экран был заблокирован (`CGSSessionScreenIsLocked=Yes`),
AWT/CEF-probe не дошёл до композиции; probe-код и процессы удалены, оставшаяся проверка —
живой GUI-прогон карточки выше вьюпорта/с баннером/resize на разблокированном экране.

**HTML-предпросмотр (macOS arm64, 2026-12-24).** На упакованном приложении, собранном JDK 25
(`createDistributable`, production-конфиг, реальные данные) проверено: вложение
`елочный-шар.html` в чате открывается оверлеем с шапкой («назад», имя файла, «Открыть в
браузере») и отрисованной страницей, inline-скрипт выполняется (снежинки видны); «назад»
возвращает в чат. Из «Файлов» тот же файл открывается предпросмотром, «назад» возвращает список
с сохранённым состоянием. В широкой двухпанельной раскладке (окно 1100×760) левая колонка
контактов видна и не перекрывается оверлеем. «Открыть в браузере» открывает Vivaldi на
`file:///Users/eugene/Library/Caches/AgiMate/…/елочный-шар.html`. После закрытия предпросмотра в
`$TMPDIR/agimate-cef-*` нет строк `елочный`, `agimateview` или `document.html`; после закрытия
окна временный кэш удалён, helper-процессов нет, выход с кодом 0. Временный probe (удалён до
коммита) поверх production `HtmlPreviewOverlay`/`PlatformHtmlPreview` на вредоносной странице
подтвердил: inline-скрипт выполняется (`href=agimateview://preview/document.html`);
fetch/XHR/WebSocket/`<img>` на локальный HTTP/HTTPS-сервер отклонены; `sendBeacon` вернул
`true`, но соединения не было; сервер принял 0 соединений; `fetch('file:///etc/passwd')`,
клики по `file://` и внешним ссылкам и
`location.href` на `https://example.com` не меняют URL — навигация отменена; `alert`
возвращает управление, `window.open` возвращает `null`; `<a download>` файла не создаёт;
`<input type="file">` + реальный клик не открывают диалог. Ошибка CEF/`onFailed` живьём не
воспроизводилась (путь проверен код-ревью и логикой оверлея/хоста; Compose UI-тестов на
`HtmlPreviewOverlay` и `PlatformHtmlPreview.desktop` нет). **Отдельно:** `./gradlew :desktopApp:run`
на JBR Android Studio падает при открытии предпросмотра в JOGL/AppKit (`OSXUtil_DestroyNSWindow0`,
`Must only be used from the main thread`) — та же известная особенность `run`/JBR из Task 9, не
дефект продукта; на упакованном приложении с JDK 25 краша нет. **Windows x64 и Linux x64
HTML-предпросмотр — NOT VERIFIED (блокеры приёмки):** открыть HTML из «Файлов» и вложения чата,
проверить отрисовку и inline-скрипт, блокировку сети/`file://`/диалогов/popup'ов/скачиваний/
файлового пикера, «Открыть в браузере», возврат и очистку кэша.

Версия одна на Android, desktop и iOS — `agimateVersion` в `gradle.properties` (semver `M.m.p`);
`settings.gradle.kts` проверяет её до настройки проектов (major/minor ≤ 255 — предел Windows MSI в
`validatePackageVersions()` Compose Desktop, patch ≤ 999 — разрядность формулы `versionCode`:
`major * 1_000_000 + minor * 1_000 + patch`). Android берёт из неё `versionName`/`versionCode`,
desktop — `packageVersion` и `BuildInfo.VERSION_NAME`, iOS — `CFBundleShortVersionString`/
`CFBundleVersion` в генерируемом `Info.plist` и `IosBuildInfo.VERSION_NAME`. jpackage на macOS
отклоняет app-version с первым числом `0`, поэтому для `agimateVersion` вида `0.x.y` в macOS-пакет
подставлялась версия `1.0.0` (CFBundle и имя DMG — `1.0.0`, остальные — `0.x.y`); начиная с
`1.0.0` значения совпадают.

### iOS

`iosArm64()` и `iosSimulatorArm64()` (без `iosX64`) объявлены в `shared/build.gradle.kts`; обе цели
собирают статический `Shared.framework` (`baseName = "Shared"`, `isStatic = true`) — Xcode линкует
его напрямую, без встраивания dynamic-бинаря и отдельной подписи. Deployment target 16.0, bundle
id `ru.agimate.chat`, продукт `AgiMate.app`; единственная новая Gradle-зависимость —
`ktor-client-darwin`. Xcode-проект `iosApp/iosApp.xcodeproj` написан вручную (pbxproj, общая
схема, `Package.resolved`), в нём две скрипт-фазы: «Generate Info.plist» (подставляет
`agimateVersion` из `gradle.properties` в gitignored `iosApp/iosApp/Info.plist` из
`Info.plist.in`) и «Compile Kotlin Framework» (`./gradlew :shared:embedAndSignAppleFrameworkForXcode`).
Версия и dev-флаг зашиваются в генерируемый `IosBuildInfo` задачей `generateIosBuildInfo` из
`AGIMATE_DEV=1`/`-PagimateDev=true`, как `BuildInfo` на desktop; `iosAppConfig` по умолчанию prod
(`https://api.agimate.io` / `https://www.agimate.io`), dev — `http://localhost:8000` /
`http://localhost:3000` с `allowOriginOverride = true`; в рантайме переменные окружения не читаются.

`IosPlatformDeps(config, realtimeBridgeFactory, visibility)` передаёт в граф `AppConfig`,
`PlatformCapabilities.Ios` и фабрику моста realtime; `IosBindings` — единственный
`@BindingContainer` iOS (явные `@Provides` для `AppConfig`, `RealtimeTransportFactory`,
`AppVisibility`, `IosKeyStore`, `IosOAuthCoordinator`, `IosUrlOpener`, `IosPaths`, `IosPhotoSaver`),
остальные контракты приходят `@ContributesBinding`-реализациями из `iosMain`.

**Хранилища и секреты.** `IosSettingsStore` отображает каждый файл настроек в отдельный suite
`NSUserDefaults` с именем `ru.agimate.<file>` (префикс не совпадает с bundle id, как требует Apple):
имена файлов и ключей те же, что на Android/desktop, `clear(file)` удаляет только свой persistent
domain, `sync` вызывает `synchronize()`, `Int` и `Long` идут через 64-битный `NSInteger`. Ключ
шифра секретов — 32 случайных байта в Keychain (`kSecClassGenericPassword`, service
`ru.agimate.chat.secret`, account = alias, `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`: ключ
не уезжает в бэкап на другое устройство); `KeychainIosKeyStore.readOrCreate` при гонке
`errSecDuplicateItem` перечитывает/обновляет item, `drop` удаляет его. `IosSecretCipher` шифрует
AES-256-CBC + PKCS7 со случайным 16-байтным IV и HMAC-SHA256 (encrypt-then-MAC, сравнение
constant-time) через CommonCrypto; формат `v1.<iv>.<ciphertext>.<mac>` в base64url без паддинга;
любая ошибка расшифровки/подмены/чужого ключа — `null`, `dropKey` удаляет ключ. Токены — через
общий `KeystoreTokenStore` над `IosSettingsStore` + `IosSecretCipher`. `IosCrypto` — SHA-256 через
CommonCrypto (`CC_SHA256`) и `SecRandomCopyBytes`.

**Платформа и ввод.** `IosDeviceInfo`, `IosLogger`, `IosMotionScale`
(`UIAccessibilityIsReduceMotionEnabled`), `IosPlatformFormatters`
(`NSDateFormatter`/`NSByteCountFormatter`), `IosLocaleProvider` + `LocalAppLocale.ios.kt`
(`AppleLanguages`), `IosAppVisibility` (scene phase), `IosNetworkMonitor` (`NWPathMonitor`),
`IosHttpEngine` (Ktor Darwin), `IosUploadSource` (ленивое чтение `NSData` на IO, security-scoped
доступ для пикера), `IosExternalActions` (`UIPasteboard`, `UIActivityViewController` для
share-sheet, `QLPreviewController` для открытия файла, `UIApplication.openURL` для https-ссылок;
`clipboardConfirmsItself = false`), `PlatformPickers.ios.kt` (`UIDocumentPickerViewController` с
`asCopy = true`; `UIImagePickerController` только при доступной камере — на симуляторе
`rememberPhotoPicker` возвращает `null`; `rememberNotificationPermission` — no-op;
`rememberSaveGate` выполняет действие сразу). `IosPushTransport` и `IosNotificationPresenter` —
осознанные no-op заглушки: пушей в iOS v1 нет (`push = false`), APNs и entitlement-ы не
подключаются; `UNUserNotificationCenter` и `registerForRemoteNotifications` не вызываются.

**Файлы.** `IosPaths` задаёт `Library/Caches/AgiMate` (кэш) и `Documents/AgiMate` (документы;
`UIFileSharingEnabled`/`LSSupportsOpeningDocumentsInPlace` в Info.plist делают его видимым в
«Файлах»). `IosFileStore` кэширует вложения по ключу `id@версия` (`.part` → атомарный перенос),
`save()` картинки сохраняет через Photos с доступом add-only (`PHAccessLevelAddOnly`,
`NSPhotoLibraryAddUsageDescription`), остальные файлы — в `Documents/AgiMate` с уникальными именами
и `SavedTo.DOCUMENTS`; `clear()` стирает кэш и кэши Coil, но не сохранённые документы. Камера пишет
снимок в `cache/camera/IMG_<uuid>.jpg`. `IosCachedFile` — обёртка над `NSURL`; `PhotosLibrarySaver`
— сохранение в галерею.

**Вью.** `PlatformViewHost.ios.kt` строит `IosViewHostController` поверх `WKWebView` (в
`UIKitView`, `key(controller)`), шаблон `host.html` читается асинхронно из общего ресурса
`composeResources/files/views/host.html` (`loadViewHostTemplate`), а не из строки в платформе.
Адреса и политика обёртки — общие `ViewHostAddress`/`viewWrapperCsp`, сборка — общий
`buildViewWrapper`. Собственная схема `agimateview://views` (`host.html` и `page.html`, origin
сверяется равенством, без поддоменов) обслуживается `WKURLSchemeHandler`: `IosViewSchemeHandler`
— тонкий адаптер общего `ViewHostDocumentResponder` (одноразовая выдача, `403` после повтора и
после release, `Content-Type`, `Content-Security-Policy` и `Cache-Control: no-store` заголовками).
`WKWebsiteDataStore.nonPersistentDataStore()` не персистит данные сайта. Навигация идёт через
общий `ViewNavigationRule` (свои документы разрешены, внешний `https` главного фрейма уходит в
`onOpenLink`, остальное отменяется); мост — `IosViewBridge` поверх общего `parseViewBridgeEnvelope`
и `encodeViewBridgeRpc`: только `hello`/`rpc` с верным токеном экземпляра из main-frame и точного
origin, окна/алерты/файловые пикеры JS подавлены (`WKUIDelegate`), протокол, вызовы и доставка
данных инлайн-вызова — общий `ViewHostSession`; `rememberPlatformViewAvailable() = true`.
`IosViewBridgeTest` и `IosViewHostControllerReleaseTest` покрывают адаптер в `iosTest`, общая
логика responder/сессии/политики — в `commonTest`; enforcement CSP и inline-скриптов на
кастомной схеме проверен живьём в симуляторе (strict 0/0, разрешённые origin 4/4, чужие 0/0).

**Вход через провайдера.** `IosSchemeOAuthRedirectConfig` делегирует `IosOAuthCoordinator`:
`openRound()` возвращает `AuthConfig.schemeRedirect` (`agimate://auth`), `callbacks` — поток URL из
completion'а текущей `ASWebAuthenticationSession`, `acceptsLoopbackRedirects = false`. Колбэк
приходит не через `AppHost.onDeepLink`/`onOpenURL`, а только completion'ом сессии; координатор
держит текущий круг и сверяет его по идентичности, поэтому запоздалый/отменённый колбэк прошлого
круга не завершает новый. `IosWebAuthSession` запускает `ASWebAuthenticationSession` на main-потоке
с callback-схемой `agimate` (`prefersEphemeralWebBrowserSession = false`, чтобы делить cookie с
Safari), отмена/ошибка/`?error=` дают исход `Cancelled`/`Failed`. `IosBrowserLauncher` сначала
проверяет `isSafeWebUrl` (`http` только dev-конфиг с `allowOriginOverride`, иначе только `https`), а
затем `isIosOAuthUrl`: auth-сессия вооружается только для URL старта OAuth2 строго на
`OriginProvider.userBase` (схема, хост, эффективный порт), путь
`<userBase>/oauth2/authorization/<провайдер>` (один сегмент `[A-Za-z0-9_-]+`) и ровно один
`redirect_to=agimate://auth`; все остальные ссылки (планы, ссылки из вью, чужой origin) открываются
системным браузером через `UIApplication.openURL`. Universal links не используются
(`appLink = false`, associated domains не добавляются); бэкенд для iOS не меняется — `agimate://auth`
уже разрешён. `AppModel.open(url:)` в Swift игнорирует схему `agimate`, чтобы посторонний deep
link не обходил сессию и не трогал её круг.

**Realtime.** Kotlin-фасад `IosRealtimeBridgeFactory`/`IosRealtimeBridge`/`IosRealtimeNativeSubscription`
(плюс `IosRealtimeTokenRequester`, слушатели соединения и подписки) намеренно не-suspend, чтобы
Swift не видел `KotlinSuspendFunction*`, `KotlinByteArray`, `KotlinThrowable` и переименование
`new*`. `IosRealtimeTransport` (Kotlin) переводит этот фасад в общий `RealtimeTransport`:
suspend-провайдеры токенов идут через `IosRealtimeTokenRequester`, `NSData` публикаций — в
`ByteArray`, события/коды/`recovered`/`wasRecovering` передаются без искажений, `close()` рвёт
реконнект. Единственный Swift-код, реализующий Kotlin-интерфейс, — `SwiftCentrifugeRealtime.swift`
(`SwiftCentrifugeRealtimeFactory`/`SwiftCentrifugeRealtimeTransport`/`SwiftCentrifugeSubscription`)
поверх `centrifuge-swift` 0.11.0 (SwiftPM, версия закреплена в `Package.resolved`; транзитивный
`swift-protobuf` 1.44.0). Логика адаптера проверена `IosRealtimeTransportTest` на фейковом мосте,
Swift-мост компилируется и линкуется в Debug/Release-сборках; живое realtime против бэкенда без
бэкенда не проверялось.

**SwiftUI-оболочка и жизненный цикл.** `iOSApp.swift` — одно-параметрический `.onChange(of:
scenePhase)` (iOS 16), `onAppear { model.appeared() }`, `.onOpenURL`; `ContentView.swift`
объявляет `ComposeView: UIViewControllerRepresentable` над `MainViewController(host:)`, который
`iOSApp.swift` использует как корень; `AppModel` владеет `IosPlatformDeps` и `AppHost`.
`onAppResumed()` вызывается при первом `.active` (явно из `onAppear`, не полагаясь на
`onChange`) и при переходе background → active, но не при inactive → active вокруг системных
sheet (`ASWebAuthenticationSession`, share-sheet), иначе висящий `WaitingForBrowser` сбросился
бы до прихода колбэка; `visibility.visible` ложна в background/inactive.
`NSAllowsLocalNetworking` включён в `Info.plist.in` для всех сборок (localhost нужен только
dev-конфигу); `NSAllowsArbitraryLoads` не включается; пушей/background mode ключей нет.
`Info.plist.in` также задаёт `CFBundleURLTypes` со схемой `agimate`, `UIFileSharingEnabled`,
`LSSupportsOpeningDocumentsInPlace`. Английские тексты разрешений камеры и Photos по умолчанию
заданы в `Info.plist.in` (`NSCameraUsageDescription`/`NSPhotoLibraryAddUsageDescription`), а
локализованные переопределения лежат в `iosApp/iosApp/en.lproj/InfoPlist.strings` и
`iosApp/iosApp/ru.lproj/InfoPlist.strings`.

## Чистота commonMain и `verifyCommonPurity`

В `commonMain` запрещены импорты `android.*`, `androidx.activity.*`, `androidx.browser.*`,
`androidx.webkit.*`, `androidx.compose.material.icons.*`, `java.*`, `javax.*`, `okhttp3.*`,
`retrofit2.*`, `io.github.centrifugal.*`, `ru.rustore.*`, `com.google.*`, `org.json.*`,
`org.cef.*`, а также `R` и `BuildConfig`. `coil3.*` разрешён: Coil 3 — мультиплатформенная
библиотека. Вместо JVM-API —
общие: `kotlin.time.Instant` (не `java.time.Instant`), `kotlin.uuid.Uuid` (не `java.util.UUID`),
`okio` для потоков и байтов, `kotlinx.datetime` для дат, `kotlinx.atomicfu` для синхронных
блокировок. Всё iOS-специфичное (`platform.*`, `Foundation`, `UIKit`, `Security`, `WebKit`,
`NS*`, `kotlinx.cinterop`) живёт только в `shared/src/iosMain` и `shared/src/iosTest`; Swift —
только в `iosApp`.

Тот же шаг ловит скрытые платформенные вызовы, которых не видно по импортам: запрещены
`System.currentTimeMillis()`, `LocalContext`, `LocalConfiguration`, `LocalActivity`,
`androidx.activity.compose.BackHandler`, `String.format(` и полностью квалифицированные
`org.cef.*` (как и `android.*`/`java.*`/`javax.*`). Скан идёт по представлению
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

## Границы пакетов и `verifyLayering`

Запрещённые направления импортов и полностью квалифицированных ссылок между пакетами
`commonMain`, а также циклы между пакетами проверяет задача `verifyLayering`. Источник
истины — таблица правил и список исключений `layeringAllowlist` в `shared/build.gradle.kts`;
здесь зафиксирован контракт, а не дубль реализации.

| Источник (пакет файла) | Запрещённые цели |
|---|---|
| `design` (`ru.agimate.mobile.design` и подпакеты) | любой внутренний пакет `ru.agimate.mobile.*` |
| `data` (`ru.agimate.mobile.data` и подпакеты) | `feature.*`, `app.*`, `navigation.*`, `design`; `core.*` — всё, кроме `core.network`, `core.platform`, `core.ui.text`, `core.di`, `core.views` |
| `feature` (`ru.agimate.mobile.feature` и подпакеты) | `app.*`, `navigation.*`, `design`, а также `feature.*` (только через allowlist) |
| `core` (`ru.agimate.mobile.core` и подпакеты) | `feature.*`, `navigation.*`, `app.*`, `data.*` |
| `app` (`ru.agimate.mobile.app` и подпакеты), `navigation` (`ru.agimate.mobile.navigation` и подпакеты) | без ограничений (композиционные корни) |

Импорт нормализуется до внутреннего пакета по самому длинному совпадающему префиксу из
объявленных в `commonMain` пакетов: `import ru.agimate.mobile.core.ui.text.UiText` относится к
`ru.agimate.mobile.core.ui.text`. Внешние импорты и сгенерированные ресурсы не проверяются. Скан
проверяет импорты и полностью квалифицированные ссылки `ru.agimate.mobile.*` в коде; строки
`package` и `import` в FQN-скане исключены, а комментарии и строковые литералы не
проверяются. Покрыт только `commonMain`: утечки в `jvmShared`, `iosMain` и `desktopMain` не ловятся.

Циклы между пакетами `commonMain` запрещены: сильные компоненты связности графа зависимостей
пакетов (импорты и FQN-ссылки, Tarjan) размера больше одного валят задачу. `layeringAllowlist`
циклы не прощает — он подавляет только нарушения направлений. Сообщение печатает состав
каждого SCC и рёбра `file:line` внутри него.

Текущие исключения — только в `layeringAllowlist` в `shared/build.gradle.kts` (источник истины);
каждая запись обязана иметь причину. Запись действует на весь файл и подавляет все его нарушения.
Если файл исчез или нарушений в нём больше нет, запись становится мёртвой и задача падает с
заголовком `Мёртвые записи allowlist:` и путями по одному на строку — исключение нужно удалить
вместе с причиной. Нарушение печатается как
`ru/agimate/mobile/.../File.kt:<строка>: <откуда> -> <куда> [<правило>]`.

Проверка запускается задачами:

```bash
./gradlew :shared:verifyLayering :shared:verifyLayeringSelfTest
```

`verifyLayeringSelfTest` гоняет `LayeringCheck` на временных фикстурах. CI выполняет обе задачи
рядом с `verifyCommonPurity` в обоих джобах — `build` и `ios`.

### Когда дробить `:shared` на модули

Один модуль `:shared` остаётся осознанным решением. Дробить его — не по счётчику файлов и не по
разовому времени линковки, а по одному из триггеров:

- **Второй потребитель или новый таргет** (web, нативный UI) — сразу: общие контракты и модели
  выносятся в отдельный модуль, чтобы новый потребитель не тянул Compose-UI.
- **Устойчивая параллельная работа ≥2 человек или агентов** над разными фичами — тогда сплит
  идёт по вертикалям `feature:*`, а не по слоям: конфликты возникают в `strings.xml`,
  `MainGraph.kt`, `AppRoot.kt` и `AppGraph.kt`, и вертикальный модуль разводит владение ими.
  Сплит по слоям (`data`, `core`, `ui`) эти конфликты не убирает и добавляет только отдельную
  сборку.
- **Измеримый рост времени компиляции `commonMain` или линковки iOS-фреймворка сверх заранее
  заданного бюджета** — выносится то, что даёт этот рост по замерам.

При сплите — один umbrella-модуль с `iosArm64`/`iosSimulatorArm64` и `export(project(...))` для
Swift-видимых типов. До этого спайком проверить агрегацию `composeResources` собственных
модулей с iOS-фреймворком. Первый кандидат — `core/platform` после выноса туда
CompositionLocals и `expect`-функций, а не `feature:*` сразу.

### Осознанные не-цели

- `UiText` остаётся в `core/ui/text`, а не переносится в отдельный модуль: на него завязаны и
  `data`, и `feature`, и `core`, и перенос — отдельная задача с широким радиусом правок.
- Единый `expect/actual AppBuildInfo` не вводится: `BuildConfig` (Android), `BuildInfo` (desktop)
  и `IosBuildInfo` (iOS) генерируются разными механизмами.
- Общий KMP-клиент Centrifugo не пишется и `jvmShared` не правится: `CentrifugeRealtimeTransport`
  в `jvmShared` и Swift-мост в `iosApp` уже покрывают цели.
- `:shared` не дробится на Gradle-модули, пока не сработал ни один из триггеров выше.
- `PushSubscriptions` не переносится в `data/push`, `RealtimeEvents` не выносится из
  `core.realtime` — это принятые исключения из правил границ пакетов (см. `layeringAllowlist`).
  `RealtimeTokenApi` остаётся в `core.realtime`, а не выносится в отдельный модуль, — это его
  текущая раскладка, в allowlist он не входит.
- `FilesViewModel` с тем же паттерном `withFile`/`withFreshLink`/`notice`/`working`/`clearNotice`/
  `refreshedImages`, что вынесен из `ChatViewModel` в `ChatFileActionsController`, не сводится с
  контроллером в этой серии — отдельный follow-up, чтобы не расширять скоуп.

## Как добавить платформенный контракт

1. **Контракт** — в `shared/src/commonMain/kotlin/ru/agimate/mobile/core/platform/`. Интерфейс
   (при необходимости с чистыми функциями рядом) и KDoc: смысл, семантика ошибок и отсутствия
   значения, строка со ссылкой на реализации — для новых контрактов «Android-реализация —
   `ИмяКласса`», «Desktop-реализация — `ИмяКласса`» и «iOS-реализация — `ИмяКласса`» (в уже
   существующих контрактах остался исторический KDoc «Временная Android-реализация —
   `ИмяКласса`»; переписывать его не обязательно). В сигнатурах только общие
   типы: `String`, `ByteArray`, доменные модели, suspend-функции для ввода-вывода.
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
4. **iOS-реализация** — постоянная, в `shared/src/iosMain/kotlin/ru/agimate/mobile/core/...`, по тем
   же правилам Metro; `platform.*`-импорты допустимы только здесь. Если возможности на iOS v1 нет
   (как пуши), реализация — осознанная no-op заглушка, а экран скрывает функцию по флагу
   `PlatformCapabilities.Ios`, а не по проверке ОС. Явные `@Provides` (если супертипов несколько
   или нужен один экземпляр между графом и Swift-оболочкой) — в `IosBindings`. Realtime-мосты,
   требующие Swift API, описываются не-suspend фасадом в `core/realtime` и реализуются в
   `iosApp` (как `IosRealtimeBridge`) — Swift не должен видеть `KotlinSuspendFunction*`,
   `KotlinByteArray`, `KotlinThrowable`.
5. **Фейк** — в `shared/src/commonTest/kotlin/ru/agimate/mobile/testing/Fakes.kt` (там уже лежат
   `InMemorySettingsStore`, `FakeSecretCipher`, `FakeCrypto`, `RecordingLogger`,
   `FakeLocaleProvider`, `MutableNetworkMonitor`, `FakeRealtimeTransport`, `FakeTokenStore`). Фейк
   повторяет контракт, включая имена файлов/ключей хранения и смысл «секрета нет».
6. **Тесты** — общая логика проверяется в `commonTest` с фейком; то, что проверяется только на
   Android-рантайме или связано с Android-хостом, остаётся в `androidHostTest`/`androidTest`;
   iOS-специфичное — в `shared/src/iosTest`.
7. **Проверка** — `:shared:compileKotlinDesktop`, `:shared:desktopTest`,
   `:shared:verifyCommonPurity`, `:shared:verifyLayering`, `:desktopApp:compileKotlin`,
   `:shared:compileKotlinIosArm64`, `:shared:compileKotlinIosSimulatorArm64`,
   `:shared:iosSimulatorArm64Test` (arm64 macOS с симулятором), затем сборка Android-цели; на macOS
   дополнительно `:desktopApp:createDistributable` или `:desktopApp:packageDmg`, а для iOS —
   `xcodebuild` Debug (симулятор) и Release (устройство, `CODE_SIGNING_ALLOWED=NO`). Новая
   зависимость между пакетами не должна нарушать `verifyLayering`; запись в `layeringAllowlist` —
   только с причиной и только временно.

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
`AppLanguage` и `TranslationParityTest`. Манифестные строки iOS (имя приложения и тексты
разрешений камеры/Photos) живут отдельно в `iosApp/iosApp/{en,ru}.lproj/InfoPlist.strings` и в
`Info.plist.in`, а не в `composeResources`.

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
3. **`authPlugin`** — на каждой попытке ставит `Authorization: Bearer …` из текущего токена
   порта `AuthTokenProvider` (`core/network`). На `401` один раз вызывает `refreshTokens`
   (обновление однопоточное, single-flight, — реализация `TokenRefresher` в `core/auth`),
   закрывает тело старого ответа и повторяет запрос со свежим токеном; атрибут `AuthRetried`
   не даёт зациклиться, а неудача обновления оставляет исходный `401`. Порт нужен, чтобы
   `core/network` не импортировал `core/auth`.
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
`desktopMain` — `DesktopHttpEngine` (оба поверх Ktor OkHttp), в `iosMain` — `IosHttpEngine` (Ktor
Darwin, `ktor-client-darwin`), в тестах — `MockEngine` (`mockClient` в
`commonTest/core/network/TestHttp.kt`). Ошибки статуса `requestApi`/`requestApiContent`/
`requestRaw` превращают в `ApiException.of` с текстом сервера, обрывы — в `ApiException.Offline`.

Новый плагин добавляют в `commonMain` (`core/network/`), ставят в `NetworkModule` на нужное место
и проверяют в `commonTest` через `mockClient`, в том числе порядок относительно повторов.

## Где лежат тесты

- **`shared/src/commonTest/kotlin`** — тесты общей логики. Их прогоняют три цели:
  `./gradlew :shared:desktopTest` (чистая JVM), `./gradlew :shared:testAndroidHostTest` (JVM
  Android-хоста) и `./gradlew :shared:iosSimulatorArm64Test` (бинарник на iOS-симуляторе; нужен
  arm64 macOS с Xcode и iOS Simulator runtime). Ассерты — `kotlin.test`, сеть — `MockEngine`,
  платформы — фейки из `testing/`. Здесь нельзя опираться на JVM-классы (`java.time`,
  `java.util.UUID`, JUnit4) и Android-хост.
- **`shared/src/androidHostTest/kotlin`** — только то, что требует Android-хоста: JUnit4,
  `java.io`/`javax.xml`, разбор ресурсов (`TranslationParityTest`), сборка обёртки вью
  (`ViewWrapperTest`). Android-хост-JVM — не рантайм Android: `R` и resource-таблицы доступны
  (`isIncludeAndroidResources = true`), но фреймворк — нет.
- **`shared/src/desktopTest/kotlin`** — тесты только desktop-цели, включая desktop-реализации
  (`DesktopPaths`, `DesktopFileSecurity`, `DesktopFileStore`, `DesktopSettingsStore`,
  `DesktopSecretCipher`, `DesktopPicker`, `DesktopNetworkMonitor`, `DesktopBrowserLauncher`,
  `LoopbackOAuthRedirectConfig`, `CentrifugeRealtimeTransport`, `DesktopUploadSource`,
  `DesktopCefRuntimeTest`, `DesktopSandboxBrowserTest`, `DesktopViewBridgeTest`,
  `DesktopViewSchemeHandlerTest`, `DesktopQueryDispatcherTest`, `DesktopHtmlPreviewResponderTest`,
  `DesktopExternalActionsTest`) и `ComposeResourcesSmokeTest`: Compose-ресурсы читаются на
  desktop-JVM и не читаются в Android-хост-тесте. Общая логика вью и HTML-предпросмотра
  (`ViewHostSession`, `ViewHostDocumentResponder`, `ViewCsp`, `ViewSandboxPolicy`,
  `ViewBridgeCodec`, `ViewProtocol`, `isHtmlFile`/`HtmlPreviewState`, флаги возможностей)
  проверяется в `commonTest`
  (`ViewHostDocumentResponderTest`, `ViewHostSessionTest`, `ViewSandboxPolicyTest`,
  `ViewBridgeCodecTest`, `ViewCspTest`, `ViewSurfaceVisibilityTest`, `InlineViewsTest`,
  `HtmlPreviewTest`, `PlatformCapabilitiesTest`), то есть в том числе в `desktopTest`.
- **`shared/src/iosTest/kotlin`** — тесты iOS-цели: `IosTargetTest`, `IosGraphTest`, `IosConfigTest`,
  `IosSettingsStoreTest`, `IosCryptoTest`, `IosSecretCipherTest`, `IosTokenStoreTest`,
  `IosLocaleProviderTest`, `IosPlatformFormattersTest`, `IosNetworkTransitionTest`,
  `IosPickerSourcesTest`, `IosFileStoreTest`, `IosUploadSourceTest`,
  `IosBrowserLauncherTest`, `IosOAuthCoordinatorTest`, `IosViewBridgeTest`,
  `IosViewHostControllerReleaseTest`, `IosRealtimeTransportTest`. `commonTest` там тоже исполняется;
  в `iosTest` один `@Ignore` (реальный Keychain требует app-bundle с подписью).
- **`androidApp/src/androidTest/java`** — инструментальные тесты на устройстве/эмуляторе (живой
  WebView); компилируются задачей `:androidApp:compileDevDebugAndroidTestKotlin`.

`:shared:testAndroidHostTest` запускает `commonTest` и `androidHostTest` вместе, `desktopTest` —
`commonTest` и `desktopTest`, `iosSimulatorArm64Test` — `commonTest` и `iosTest`.

**CI.** Джоба `build` в `.github/workflows/ci.yml` на Ubuntu гоняет
`:shared:verifyCommonPurity`, `:shared:verifyLayering`, `:shared:verifyLayeringSelfTest`,
`:shared:compileKotlinDesktop`, `:shared:desktopTest`, `:shared:testAndroidHostTest`,
`:androidApp:lintDevDebug`, `:androidApp:assembleProdDebug`, `:androidApp:assembleProdRelease`,
`:androidApp:compileDevDebugAndroidTestKotlin` и `:desktopApp:compileKotlin`. Джоба `ios` на
`macos-latest` проверяет arm64, Xcode и iOS Simulator runtime, затем гоняет
`:shared:verifyCommonPurity`, `:shared:verifyLayering`, `:shared:verifyLayeringSelfTest`,
`:shared:compileKotlinIosArm64`, `:shared:linkDebugFrameworkIosSimulatorArm64`,
`:shared:iosSimulatorArm64Test` и собирает Debug под симулятор через `xcodebuild`
(`CODE_SIGNING_ALLOWED=NO`, `generic/platform=iOS Simulator`).
Локально `ios`-джоба до пуша/PR не проверяется; TestFlight и подпись в CI не входят (нужны
секреты Apple Developer вне репозитория).

**Ручные ограничения iOS-проверки.** В симуляторе нет камеры (`rememberPhotoPicker` возвращает
`null`); Keychain (а значит и реальный вход) работает только в приложении с подписью — сборка
`CODE_SIGNING_ALLOWED=NO` не имеет entitlement `application-identifier` и получает `-34018`
(`errSecMissingEntitlement`); подпись и TestFlight выполняются вручную владельцем Apple Developer
аккаунта (сертификаты/профили в репозиторий не попадают). Живые вход через провайдера,
сохранение в Photos, камера и realtime против бэкенда требуют внешних условий и, если не
проверены, честно отмечаются как непроверенные; `xcodebuild` Release без подписи проверяется
локально. Живое исполнение `WKWebView`-хоста с CSP проверено в симуляторе (см. раздел iOS).

## Правило для нового кода

**Новая возможность пишется по правилам `commonMain`.** Весь UI, ViewModel-и и навигация живут в
`commonMain`; `androidMain`/`desktopMain`/`iosMain` — только платформенные реализации контрактов,
`actual`-возможности и оболочки. Новая логика идёт в `commonMain`, платформенное — через контракт
`core/platform`, строки — через `composeResources` и `UiText`. Не добавляйте в `commonMain` прямые
зависимости от Android, iOS-фреймворков (`platform.*`, `Foundation`, `UIKit`, `Security`,
`WebKit`, `kotlinx.cinterop`), `okhttp`, `Retrofit`, `java.*`, `R`, `LocalContext`; Swift-код
живёт только в `iosApp`. Если экрану нужна платформенная операция, сначала заведите контракт и
реализуйте его на всех платформах; если функции на платформе нет — спрячьте её флагом
`PlatformCapabilities`, а не проверкой ОС.

## Недоверенный HTML: одна песочница на все поверхности

Модель одна для всех поверхностей с недоверенным HTML (вью MCP и HTML-предпросмотр из «Файлов»
и вложений чата, планы `desktop-cef-views` и `desktop-html-preview`) и для всех платформ; новый
экран или движок не заводит своих правил безопасности.

- **Две поверхности — один слой песочницы.** Вью MCP — доверенная обёртка `host.html` +
  `iframe sandbox="allow-scripts"` + мост `ViewBridgeCodec`. HTML-предпросмотр — один
  документ на `agimateview://preview/document.html`, без обёртки и без моста: нативный канал в
  документ не внедряется. Обе поверхности работают поверх одного нижнего слоя песочницы
  (`DesktopSandboxBrowser` на desktop), а не настраивают браузер сами.
- **Только общие компоненты.** Адреса и origin — `ViewHostAddress`; одноразовая выдача
  документов вью с отказом на повтор — `ViewHostDocumentResponder` (`ViewHostDocumentResponse`);
  HTML-предпросмотр отдаёт сырой файл через свой маленький `DesktopHtmlPreviewResponder`
  (`DesktopDocument.FileBytes`, `ViewCsp.policy(null)`, `ViewNavigationRule` с точным хостом
  `preview`), а не через `ViewHostDocumentResponder`: у него нет обёртки и моста, только байты
  файла. Протокол, инлайн-вызовы и порядок ответов — `ViewHostSession`; CSP —
  `ViewPolicy`/`ViewCsp`; сеть и навигация — `decideViewResourceRequest` и `ViewNavigationRule` (точный origin,
  подресурсы, редиректы, главный фрейм и подфрейм); разбор моста —
  `parseViewBridgeEnvelope`/`ViewBridgeCodec`. Платформенные адаптеры
  (`DesktopViewSchemeHandler`, `IosViewSchemeHandler`) только переводят эти ответы в API
  движка. Никаких самостоятельных `startsWith` и раздельных allow-list: новый мост, схема или
  домен добавляется только в эти общие компоненты в `commonMain`.
- **Доверие только обёртке и точному origin.** Мост принимает сообщения только из главного
  фрейма обёртки на точном origin: iOS и desktop проверяют главный фрейм и origin
  (`allowedIosViewMessage`, `allowedDesktopViewMessage`), а токен — `parseViewBridgeEnvelope`
  до разбора типа сообщения. Страница в `iframe` без `allow-same-origin` не достаёт токен
  обёртки и не зовёт нативный мост напрямую.
- **CSP — только заголовком.** Политика приходит в `Content-Security-Policy` ответа
  `ViewHostDocumentResponse.Html` (у HTML-предпросмотра — в `DesktopDocument.FileBytes`); в HTML
  не встраивается `<meta>`-CSP. Документ вью получает свой заголовок из `ViewPolicy` (наследования
  от обёртки нет, у обёртки — `viewWrapperCsp`), документ предпросмотра — строгий
  `ViewCsp.policy(null)`. Заголовок и перехват сети собираются из одного `ViewPolicy`, чтобы
  разрешённое CSP и разрешённое перехватчиком не разошлись.
- **Покрытие сети — только URL-запросы.** CSP и `decideViewResourceRequest` ограничивают
  fetch/XHR/WebSocket/подресурсы, но не `RTCPeerConnection` (STUN/TURN/ICE, data channels) и не
  DNS-prefetch: эти каналы остаются вне allow-list на всех платформах (включая Android/iOS) и
  зафиксированы в `docs/roadmap.md` вместе с планом проверки отключающих флагов. Поэтому
  формулировка контракта — «нет URL-сети сверх allow-list», а не «сеть отключена полностью».
- **Недоверенный HTML не сохраняет состояние.** Движок работает с неперсистентным
  `root_cache_path` во временном каталоге процесса (чистится в `shutdown()`), а каждый браузер
  создаётся в изолированном `CefRequestContext.createContext(handler)`; в `onAfterCreated` до
  первой загрузки выставляются `BLOCK`-настройки разрешений. JS-диалоги, popup'ы, скачивания,
  файловый диалог, контекстное меню и внешние протоколы отклоняются. Профиль и кэш экземпляра
  не переживают его закрытие и не переносятся на другой экземпляр.
- **Поверх Compose (heavyweight-поверхности).** Компонент interop (канвас CEF) лежит выше
  Compose-полотна и фактически не обрезается предками: Compose 1.13 вычисляет `clipBounds` по
  ближайшим обрезающим предкам (вьюпорт `LazyColumn`, рамка карточки) и сжимает AWT-группу, но
  heavyweight JOGL-канвас рисует полные необрезанные границы (живая проверка macOS: частично
  прокрученная карточка закрывала шапку и перехватывала клики). Оверлеи, меню, попапы и диалоги
  рисуются на том же полотне и оказались бы под канвасом; канвас также перехватывает их клики.
  Поэтому экран-владелец выставляет общий сигнал `LocalViewSurfaceHidden`, а `DesktopCefSurface`
  убирает компонент из отрисовки и hit-testing (нулевой размер `SwingPanel`, без перемонтирования
  и без потери сеанса/страницы/ввода — живая проверка ниже; уже показанная поверхность переживает
  скрытие/показ, а созданная скрытой — не создаёт/не стартует сеанс до первого показа, см.
  `PlatformViewHost.desktop`). В чате это: карточка не целиком во вьюпорте (`isItemFullyVisible`
  по `LazyListLayoutInfo`), открытые ящик, просмотрщик, диалог переименования и меню
  шапки/сообщения/вложения/композера (`ViewSurfaceOverlayTracker` + `TrackViewSurfaceOverlay`),
  а также уходящий экран на fade-переходе навигации (`viewSurfaceHiddenByTransition`).
  `size-changed` во время скрытия отбрасываются desktop-хостом (`PlatformViewHost.desktop`), а
  последняя высота карточки сохраняется; `DesktopSandboxBrowser.start` ждёт
  `onAfterCreated` + первого показа (`notifySurfaceShown`), так что скрытие до `ready` не
  загружает документ в 0×0; Android/iOS `LocalViewSurfaceHidden` не читают. Скрытие сжимает живой
  вьюпорт CEF до 0×0 (reflow страницы — осознанная цена механизма; альтернатива — рендер OSR в
  Compose-битмап — отдельный редизайн). Открытый в чате HTML-предпросмотр тоже входит в
  `overlayActive` и тем же сигналом скрывает инлайн-канвасы под собой; сам оверлей предпросмотра
  рисует `DesktopCefSurface` поверх Compose и в широкой раскладке не перекрывает контакты.
  Чистый предикат, переход и счётчик закрыты
  `ViewSurfaceVisibilityTest`; resize-гейт desktop-хоста и отложенная загрузка проверены живым
  probe и сохраняют поведение Android/iOS без изменений. Механизм опирается на внутреннее
  поведение Compose 1.13
  (`SwingInteropViewHolder` скрывает группу при пустых границах) — в чек-листе ревью есть
  smoke-пункт при обновлении Compose.
- **Renderer sandbox — инвариант и принятый риск.** Аргументы, которые передаёт наш код
  (`DesktopCefRuntime.CEF_ARGS`), никогда не содержат `--no-sandbox`, `--disable-gpu-sandbox` и
  `--single-process` (fail-closed проверка `sandboxArgumentsFailure` при инициализации
  `DesktopCefRuntime`, тест в `DesktopCefRuntimeTest`), и обходной флаг не добавляется ни на одной
  платформе. Однако живая проверка на macOS arm64 (2026-12-24) показала: **OS renderer sandbox
  NOT ACTIVE** — все helper-процессы CEF (`--type=renderer`, GPU, utility) запускаются с
  `--no-sandbox`, потому что upstream JCEF 152 в `Context::Initialize` (`native/context.cpp`)
  жёстко ставит `settings.no_sandbox = true` после чтения Java `CefSettings`, а в Java-API поля
  для переопределения нет (custom-scheme механизм JCEF рассчитан на работу без песочницы).
  Прикладная песочница вью и HTML-предпросмотра при этом работает (iframe/CSP/мост/сеть/разрешения,
  для предпросмотра — CSP/сеть/разрешения без обёртки и моста). Хелперы в
  бандле подписаны jcefbuild с hardened runtime и entitlements (`flags=0x10000(runtime)`,
  `TeamIdentifier=LJMR2TQRB5`), но подпись хелперов не включает Chromium-песочницу; сам AgiMate
  не подписан/не нотаризован и не App-Sandboxed, поэтому показатели приложения работают с
  правами пользователя. Решением 2026-12-24 риск **принят** ради включения вью и
  HTML-предпросмотра (`agentViews = true`, `inlineViews = true`, `htmlPreview = true`);
  исправление обязательно в будущем и отслеживается
  в `docs/roadmap.md` (два патча JCEF: `no_sandbox` и транспорт custom schemes; альтернативы —
  форк/другой движок/системные WebView; чек-лист приёмки macOS/Linux/Windows). При изменении
  модели угроз флаги `agentViews`/`inlineViews`/`htmlPreview` нужно снова выключить до исправления.
  Windows x64 и Linux x64 — тоже
  **NOT VERIFIED** (ожидается та же проблема JCEF): обязательные проверки (отсутствие
  запрещённых аргументов у хелперов, отсутствие sandbox-ошибок, на Linux root-owned setuid
  `chrome-sandbox` 4755 или user namespaces, `+x`, DEB `Depends`; при невозможности гарантировать
  песочницу — не отключать её) в разделе «Упаковка» README; до проверки на этих ОС включение вью
  и HTML-предпросмотра там не считать принятым.
- **Явное «Открыть в браузере».** Активное содержимое не уходит в системный браузер само:
  только явное действие пользователя после fail-closed проверки
  `DesktopExternalActions.openHtmlInBrowser` (обычный не-симлинк файл без execute-бита,
  канонический путь внутри кэша приложения без
  симлинков в предках, расширение `.html`/`.htm`/`.xhtml`; тест `DesktopExternalActionsTest`).
  Многофайловые локальные HTML-ресурсы не поддерживаются — в кэше только сам файл; ни
  предпросмотр, ни браузер не подгружают относительные ресурсы рядом с ним.
- **Android — осознанное исключение.** Android сохраняет собственный WebView-адаптер с
  фиксированным origin `https://appassets.androidplatform.net`: собственные одноразовая выдача
  и перехват `shouldInterceptRequest`, привязанные к WebView, вместо
  `ViewHostDocumentResponder`/`ViewNavigationRule`/`decideViewResourceRequest`; сеть
  ограничивает CSP из общего `ViewPolicy` (подробнее — в разделе «Desktop»). Общие
  `ViewHostSession` и `viewWrapperCsp` он использует, поведение закрыто `ViewWrapperTest` и
  общими тестами песочницы. Исключение зафиксировано здесь; новые платформы и desktop обязаны
  использовать общие политики, а не заводить вторую копию.

Новая поверхность с недоверенным HTML или новая платформа обновляет закрытый список
`expect/actual` (см. «`expect/actual` — только для `@Composable`-возможностей»), получает тесты
общей логики в `commonTest` (рядом с `ViewSandboxPolicyTest`, `ViewHostDocumentResponderTest`,
`ViewHostSessionTest`, `ViewBridgeCodecTest`, `ViewCspTest`, `HtmlPreviewTest`,
`PlatformCapabilitiesTest`) и живую проверку по чек-листу на macOS, Windows и Linux. Импорт
`org.cef.*` в `commonMain` запрещён `verifyCommonPurity`: движок
CEF живёт только в `desktopMain`.

## Чек-лист ревью

- [ ] `./gradlew :shared:verifyCommonPurity` зелёный: в `commonMain` нет `android.*`,
      `androidx.activity.*`, `androidx.browser.*`, `androidx.webkit.*`,
      `androidx.compose.material.icons.*`, `java.*`, `javax.*`, `okhttp3.*`, `retrofit2.*`,
      `centrifugal`, `rustore`, `org.json`, `org.cef.*`, `R`, `BuildConfig`, `LocalContext`,
      `LocalConfiguration`, `LocalActivity`, `System.currentTimeMillis()`, `String.format(`.
- [ ] `./gradlew :shared:verifyLayering` зелёный: импорты не нарушают таблицу направлений
      (см. «Границы пакетов и verifyLayering»), мёртвых записей в `layeringAllowlist` нет; новая
      зависимость между пакетами не нарушает `verifyLayering`, а запись в `layeringAllowlist` —
      только с причиной и только временно.
- [ ] В коде `:shared` нет `R.string`/`R.plurals` и захардкоженных строк для человека.
- [ ] Новый контракт — в `core/platform`, KDoc со ссылкой на Android-, desktop- и iOS-реализации;
      привязка в Metro (`@ContributesBinding` или `AndroidBindings`/`DesktopBindings`/`IosBindings`),
      фейк в `commonTest/testing`, тесты в `commonTest`; синглтон не держит `Activity`. Новая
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
      Android-хост, `desktopTest` — только desktop, `iosTest` — только iOS, `androidTest` — живое
      устройство.
- [ ] Новая поверхность с недоверенным HTML или новая платформа не обходит общие компоненты
      песочницы (см. «Недоверенный HTML: одна песочница на все поверхности»); тесты общей
      логики в `commonTest`, живая проверка на macOS/Windows/Linux.
- [ ] Heavyweight-поверхность вью не остаётся под внутриоконным Compose-оверлеем/меню и не
      перехватывает клики (включая уходящий экран на fade-переходе навигации); renderer sandbox
      не отключается и не обходится флагами (см. «Renderer sandbox — инвариант и принятый
      риск»).
- [ ] При обновлении Compose Desktop — smoke-проверка скрытия/показа `SwingPanel` (нулевой размер
      должен скрывать группу без отрисовки/перехвата кликов; живой probe: прокрутка, оверлеи,
      `size-changed` в скрытии, fade contacts↔chat, ввод после показа).
- [ ] Проверки проходят: `:shared:verifyCommonPurity`, `:shared:verifyLayering`,
      `:shared:compileKotlinDesktop`,
      `:shared:desktopTest`, `:shared:testAndroidHostTest`, `:desktopApp:compileKotlin`,
      `:androidApp:lintDevDebug`, `:androidApp:assembleDevDebug`,
      `:androidApp:assembleProdDebug`, `:androidApp:assembleProdRelease`,
      `:androidApp:compileDevDebugAndroidTestKotlin`, `:shared:compileKotlinIosArm64`,
      `:shared:compileKotlinIosSimulatorArm64`, `:shared:iosSimulatorArm64Test`,
      `:shared:linkDebugFrameworkIosSimulatorArm64`; на macOS — `:desktopApp:createDistributable`
      и `:desktopApp:packageDmg`, а для iOS — `xcodebuild` Debug под симулятор и Release под
      устройство без подписи.
- [ ] Комментарии и `docs/` — по-русски, коммит — по-английски и по `CLAUDE.md` (тип, объект,
      дельта, ≤72 символа, без scope и `Co-Authored-By`).
