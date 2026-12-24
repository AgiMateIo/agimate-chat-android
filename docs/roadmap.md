# Дорожная карта и принятые риски

Документ фиксирует отложенные технические решения и известные риски, которые осознанно
приняты сейчас, но должны быть закрыты отдельными задачами. Запись здесь — не разрешение
забыть о проблеме, а контракт: что именно не сделано, почему и как это исправлять.

## Desktop CEF renderer sandbox (вью и HTML-предпросмотр) — известный риск (принят 2026-12-24)

**Что сейчас.** Desktop-вью и HTML-предпросмотр работают на встроенном CEF через
`me.friwi:jcefmaven:152.0.6`
(JCEF `jcef-17e805a+cef-152.0.6+g708dc14+chromium-152.0.7977.83`). Renderer sandbox ОС
**не активен**: все helper-процессы — renderer (`--type=renderer`), GPU и utility — запускаются
с `--no-sandbox`. Причина upstream: `Context::Initialize` в `native/context.cpp` JCEF 152 после
чтения Java `CefSettings` жёстко ставит `settings.no_sandbox = true` (комментарий обосновывает
это отдельным subprocess на Windows и временным файлом для custom schemes); в Java-API
`org.cef.CefSettings` поля `no_sandbox` нет. Наши гарантии при этом действуют: аргументы
`DesktopCefRuntime.CEF_ARGS` не содержат `--no-sandbox`/`--disable-gpu-sandbox`/
`--single-process` и проверяются fail-closed (`sandboxArgumentsFailure`), но это лишь запрет
добавлять обходные флаги, а не включение песочницы.

**Что работает.** Прикладная песочница вью — как на Android/iOS:
`iframe sandbox="allow-scripts"` для MCP-вью, CSP только заголовком ответа `ViewPolicy`,
одноразовая выдача документов `agimateview` через `ViewHostDocumentResponder`, мост только из
главного фрейма обёртки с одноразовым токеном (`parseViewBridgeEnvelope`). HTML-предпросмотр
(только desktop) — тот же `DesktopSandboxBrowser`, CSP `ViewCsp.policy(null)`, одноразовая
выдача через `DesktopHtmlPreviewResponder`, без обёртки, iframe и моста. У обеих поверхностей:
отдельный неперсистентный `CefRequestContext` на браузер (кэш процесса во временном каталоге
чистится в `shutdown()`), перехват навигации/сети по allow-list (`ViewNavigationRule`,
`decideViewResourceRequest`, редиректы и подресурсы), запрет JS-диалогов, popup'ов, скачиваний,
файлового пикера, контекстного меню, внешних протоколов и BLOCK-настройки разрешений
(камера, микрофон, геолокация, уведомления, буфер). Осознанный риск — **отсутствие OS-sandbox
рендерера как defense-in-depth**: скомпрометированный Chromium renderer или баг парсера/движка
получает права процесса пользователя (и может дотянуться до файлов пользователя в пределах
этих прав, а не только до песочницы вью). Дополнительно отложены подпись/нотаризация macOS
(отдельная релизная задача); сами helper-приложения в бандле подписаны jcefbuild с hardened
runtime (`flags=0x10000(runtime)`, `TeamIdentifier=LJMR2TQRB5`), но это не включает Chromium
sandbox.

**Решение 2026-12-24.** Риск принят временно, desktop-вью и HTML-предпросмотр включены
(`PlatformCapabilities.Desktop.agentViews = true`, `inlineViews = true`, `htmlPreview = true`),
чтобы не блокировать функциональность; исправление renderer sandbox — обязательный пункт
дорожной карты до того, как недоверенный HTML станет доверенной границей безопасности продукта.
При изменении модели угроз (например, если вью или предпросмотр начнут показывать данные,
недопустимые без OS-изоляции) правильное поведение — снова выключить
`agentViews`/`inlineViews`/`htmlPreview` (как в коммите `1dff611`) до исправления.

### Почему однострочного патча `no_sandbox` недостаточно

Простого снятия `settings.no_sandbox = true` мало: JCEF 152 передаёт custom schemes в
helper-процессы через временный файл `$TMPDIR/jcef-p<pid>_scheme.tmp`. Под macOS Seatbelt
renderer-процессу запрещён доступ к `$TMPDIR`/файлам пользователя, поэтому sandboxed renderer
не читает этот файл и падает SIGSEGV при навигации на `agimateview://` (страница вью — главный
сценарий). Это подтверждено живым экспериментом на macOS с бинарным патчем `no_sandbox`:
Seatbelt становился активен, `data:`-ресурсы, `CefMessageRouter` и OSR-рендер работали, а
переход на `agimateview://` ронял renderer. Поэтому нужны **два** патча: (1) `no_sandbox` из
настроек/аргументов, а не хардкод; (2) передача custom schemes в child-процесс не через
временный файл, а через `OnBeforeChildProcessLaunch`/аргументы командной строки (или
эквивалентный защищённый канал). Отдельно в JCEF 152 есть баг склейки пути `TMPDIR` в
`util_posix.cpp` (исправлен после 152 в коммите `ad21975`, см. jcef issue #555): при
**незаданном** `TMPDIR` теряется разделитель и получается путь вида `/tmpjcef-...` — важно и для
схем, и для временных каталогов CEF на Linux.

### Альтернативные пути исправления

- **(a) Форк java-cef/jcefbuild с двумя патчами.** Патч `no_sandbox` (брать значение из
  `CefSettings`/явной настройки, не хардкодить) и транспорт custom schemes через
  `OnBeforeChildProcessLaunch`/argv вместо `jcef-p<pid>_scheme.tmp`; собрать `me.friwi`-совместимые
  артефакты под закреплённый тег CEF. Оценка: macOS + Linux — примерно 1,5–3 недели (сборка,
  упаковка, проверка схем/рендера под sandbox); Windows добавляет нативный launcher/sandbox
  library (sandbox info в главном исполняемом файле, а не в `java.exe`) — ещё порядка 3–5 недель.
  Это предпочтительный целевой путь: сохраняет один движок и общий контракт трёх платформ.
- **(b) JxBrowser 9.7.1 (коммерческий).** Песочница Chromium включена по умолчанию, меньше
  собственного нативного кода. Стоимость от $1,979 (Indie+) на проект/год; интеграция своим
  Chromium-хостом под наш контракт схем/CSP/моста/OSR — ориентировочно 2–4 недели; на Linux
  остаются требования к user namespaces/AppArmor и системным зависимостям. Требует лицензии и
  проверки, что API даёт нужные точные origin/CSP/одноразовую выдачу.
- **(c) JetBrains JCEF / JBR.** В JBR есть переключатель sandbox, но это другой рантайм и
  раскладка бинарников; API/уровень CEF (150) не совпадает с закреплённым 152; out-of-process
  режим всё равно запускает helper'ы с `no_sandbox` и упирается в ту же проблему временного
  файла custom schemes. Как основной путь не подходит без замены всего runtime-образа.
- **(d) Системные WebView (WebView2 / WKWebView / WebKitGTK).** Нативный OS-sandbox и
  обновляемый движок, но три разных хоста и потеря общего контроллера: переписывание навигации,
  CSP-заголовков, одноразовой выдачи, моста и OSR/компоновки — большой редизайн (месяцы), а не
  точечная правка.
- **(e) Выключить вью флагами.** Если модель доверия изменится и показ недоверенного HTML без
  OS-песочницы станет неприемлем, вернуть `PlatformCapabilities.Desktop.agentViews = false`,
  `inlineViews = false`, `htmlPreview = false` до готовности (a)/(b). Это
  страховка, а не исправление.

### Чек-лист приёмки исправления

- **macOS:** в командных строках renderer/GPU/utility helper'ов нет `--no-sandbox`,
  `--disable-gpu-sandbox`, `--single-process`; renderer запущен с `--seatbelt-client` (sandbox
  активен); проверка через `sandbox_check`/зонд, что renderer не читает `$HOME` и временные
  файлы пользователя (кроме собственного каталога процесса); `agimateview://` (обёртка +
  страница вью и документ HTML-предпросмотра), `CefMessageRouter`, OSR-рендер, ввод и запреты
  (сеть/диалоги/разрешения) работают;
  в логах CEF нет sandbox-ошибок; подпись/нотаризация приложения и entitlements хелперов —
  отдельный релизный пункт.
- **Linux:** процесс запущен не от root; renderer в песочнице (Seccomp 2/userns/AppArmor:
  проверить `/proc/<pid>/status` `Seccomp: 2`, namespaces и AppArmor-профиль); доступен либо
  root-owned setuid `chrome-sandbox` (режим 4755), либо unprivileged user namespaces;
  helper-бинарники исполняемы (`+x`), DEB `Depends` покрывает библиотеки; нет
  `--no-sandbox`/`--disable-gpu-sandbox` и логов «No usable sandbox!»; `TMPDIR` unset или со
  слэшем на конце склеивается корректно, без пути `/tmpjcef-...` (баг `util_posix.cpp`
  исправлен в `ad21975`).
- **Windows:** главный исполняемый файл/launcher передаёт sandbox info (в JCEF — через
  `jcef.sandbox.ptr`/нативный launcher, а не `java.exe`); helper-процессы запускаются без
  `--no-sandbox`/`--disable-gpu-sandbox`, в restricted token/job; проверить командные строки
  renderer/GPU и отсутствие sandbox-ошибок в логах; MSI-упаковка и работа без сети/WebView2.

## Сеть вью и HTML-предпросмотра: WebRTC и DNS prefetch вне CSP/allow-list (остаточный риск)

**Что сейчас.** Прикладная песочница ограничивает URL-запросы страницы (`fetch`, XHR,
WebSocket, изображения и прочие подресурсы) политикой CSP `ViewPolicy` и перехватом
`decideViewResourceRequest`/`CefRequestHandler` (на iOS — CSP, на Android — WebView-адаптер;
HTML-предпросмотр на desktop использует тот же `DesktopSandboxBrowser` и строгий
`ViewCsp.policy(null)`).
Но это **не** полный запрет сети: в Chromium `connect-src` не ограничивает `RTCPeerConnection`,
а STUN/TURN-трафик WebRTC не приходит в `getResourceRequestHandler`; DNS-prefetch и
предразрешение имён тоже могут резолвить произвольные хосты мимо allow-list. BLOCK-настройки
разрешений закрывают только камеру, микрофон, геолокацию, уведомления и буфер. То есть
недоверенная страница вью или HTML-предпросмотра всё ещё может устанавливать WebRTC-соединения
(в том числе через STUN/TURN) и провоцировать DNS-запросы. Для вью это свойство не появилось
вместе с desktop: на Android и iOS ограничение устроено так же, поэтому риск общий для всех трёх
платформ, а не регрессия desktop-ветки; HTML-предпросмотр есть только на desktop и наследует тот
же остаточный канал. Формулировки в README/`docs/kmp-architecture.md` уточнены: «нет URL-сети
сверх allow-list», а не «нет сети вообще».

**Как закрывать (идеи, требуют живой проверки на macOS/Windows/Linux).** Проверить и, если
работает, добавить в `DesktopCefRuntime.CEF_ARGS` (после проверки на всех трёх ОС, не вслепую):
`--force-webrtc-ip-handling-policy=disable_non_proxied_udp` и отключение DNS-prefetch
(например, `--dns-prefetch-disable`, а для Chromium — проверить соответствующий
`WebPreferences`/feature-флаг); проверить, не ломают ли они разрешённые `https`-подресурсы и
работу самого вью. Более строгий путь — прокси/перехват на уровне сети или отказ от сетевого
доступа страницы через отдельный сетевой стек/`CefRequestContext` с блокировкой не только URL.
Для Android/iOS — аналогичная проверка WebView/WKWebView-флагов (или явное принятие риска в
модели угроз). До закрытия при усилении модели угроз действует страховка из раздела про
renderer sandbox: выключить `agentViews`/`inlineViews`/`htmlPreview`.

## Сборка CEF-бандла и `$TMPDIR` — блокеры приёмки Windows/Linux

`CefBundleExtractor` в `desktopApp/build.gradle.kts` рассчитан на доверенный артефакт
`jcef-natives-*`, но перед приёмкой Windows x64/Linux x64 его стоит ужесточить (сейчас не
трогали, чтобы не рисковать проверенной macOS-упаковкой):

- **Неизвестные типы записей tar** (симлинки, hardlink, PAX/GNU long-name и др.) сейчас молча
  пропускаются (`skipFully`) вместо fail-fast; проверить реальный состав бандла и падать с
  понятной ошибкой на неизвестном типе.
- **`restoreExecutableBits`**: если в app image не найден ни один каталог `resources/cef`,
  функция молча ничего не делает — на Linux это оставит helper'ы без `+x` (Chromium не
  запустит их); нужен явный отказ/предупреждение, а не тихий no-op.
- **`build_meta.json`**: проверка `release_tag`/`platform` идёт подстрокой (`contains`), а не
  разбором JSON; заменить на строгий разбор (или хотя бы точный regex с экранированием), чтобы
  неверный бандл не прошёл проверку.
- **`$TMPDIR` и временные файлы JCEF на Linux/Windows**: обход склейки разделителя в
  `util_posix.cpp` JCEF 152 (потеря custom scheme при `TMPDIR` без завершающего `/`) уже
  встроен: `prepareJcefTempDirForLinux` до инициализации CEF выставляет `TMPDIR` на приватный
  `0700`-каталог процесса (`agimate-cef-*`) со слешем через `setenv`, который же служит
  `root_cache_path` и удаляется при остановке; общий `/tmp` не используется (CWE-377).
  Остаётся проверить на Linux пути с пробелами/не-ASCII, права на
  `$TMPDIR/jcef-p<pid>_scheme.tmp` и временный `agimate-cef-*`, а для Windows — пути с
  пробелами/кириллицей в `%TEMP%`.

Это блокеры приёмки Windows/Linux, а не macOS; на macOS упаковка и запуск проверены (см.
README и `docs/kmp-architecture.md`). Живая проверка HTML-предпросмотра на Windows x64 и Linux
x64 тоже **не выполнена** и остаётся блокером приёмки (как и вью): открыть HTML из «Файлов» и
вложения чата, проверить отрисовку и inline-скрипт, блокировку сети/`file://`/диалогов/popup'ов/
скачиваний/файлового пикера, «Открыть в браузере», возврат и очистку кэша; на macOS arm64 это
проверено на упакованном приложении (см. `docs/kmp-architecture.md`).
