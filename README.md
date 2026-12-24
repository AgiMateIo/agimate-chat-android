# AgiMate

A cross-platform messenger for your own AI agents — Android, iOS and desktop (macOS, Windows,
Linux). The agent list reads as a contact list, and you talk to them. Everything complicated —
integrations, skills, access policies, model choice, billing — lives in the admin interface and
does not come here.

The backend contract is described in [docs/android-app-spec.md](docs/android-app-spec.md), the
history of changes in [CHANGELOG.md](CHANGELOG.md). Comments in the code and everything under
`docs/` are in Russian; see [CONTRIBUTING.md](CONTRIBUTING.md) for why.

## Building

```
./gradlew assembleDevDebug     # points at a local backend
./gradlew assembleProdDebug    # points at https://api.agimate.io
./gradlew :desktopApp:run      # desktop window with the shared Compose UI (prod config)
AGIMATE_DEV=1 ./gradlew :desktopApp:run  # desktop against local backend and site
./gradlew :desktopApp:compileKotlin
./gradlew :desktopApp:createDistributable  # runnable desktop app image
./gradlew :desktopApp:packageDmg  # macOS DMG (packageMsi on Windows, packageDeb on Linux)
./gradlew :shared:verifyCommonPurity  # commonMain must not import platform packages
./gradlew :shared:verifyLayering  # package layering guard for commonMain
./gradlew :shared:desktopTest  # common tests on a JVM without Android
./gradlew :shared:testAndroidHostTest # common tests + Android-host tests, including translation parity
./gradlew :shared:iosSimulatorArm64Test     # shared tests on the iOS simulator (arm64 macOS)
./gradlew :shared:compileKotlinIosArm64     # Kotlin/Native compile for device (no linking to app)
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
  -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' build CODE_SIGNING_ALLOWED=NO
```

You need JDK 17 or newer and the Android SDK with platform 37. Gradle brings the rest, including
its own daemon toolchain (25) with `jpackage` for desktop packages. Building for iOS additionally
needs macOS with Xcode and an installed iOS Simulator runtime.

The CI job for iOS builds and tests on `macos-latest`; see `.github/workflows/ci.yml`.

### Desktop

The Compose UI, view models and navigation live in `shared/src/commonMain/kotlin` and build for
Android, desktop and iOS from the same code. `desktopApp` is a thin JVM entry point that opens a
window with `:shared`. The desktop implementations in `shared/src/desktopMain/kotlin` are
permanent: the app supports password sign-in and provider sign-in, chat, files, in-app HTML
preview, the system file picker, realtime over Centrifuge, and settings (theme and language,
including back to the system language, and the server address). Agent views (the views space,
full-screen views and inline views in chat) are implemented and verified by targeted probes over
the production components
(not a full real-chat/navigation UI pass) on Chromium Embedded Framework (CEF 152 /
Chromium 152) shipped inside the app — there is no engine download at start-up, and CEF
initializes lazily on the first view or HTML preview — and are **enabled** on desktop
(`PlatformCapabilities.Desktop.agentViews = true`, `inlineViews = true`, `htmlPreview = true`).
Views use the same application-level sandbox contract as on Android and iOS: one-shot document
delivery over the `agimateview` scheme, CSP in the response header,
`iframe sandbox="allow-scripts"`, a bridge
accepted only from the wrapper's main frame with its per-instance token, a separate non-persistent
request context, no URL-based network beyond the page's allow-list (fetch/XHR/WebSocket/images and
other subresources are restricted by CSP and CEF interception; **WebRTC** STUN/TURN/ICE and data
channels plus **DNS prefetch** are not covered by this allow-list and remain residual channels —
pre-existing on Android/iOS too, see `docs/roadmap.md`), and no dialogs, popups, downloads, file
pickers or device permissions. Push notifications, camera capture and the share sheet are not
available; they are hidden through `PlatformCapabilities.Desktop` flags (`push = false`,
`photoCapture = false`, `shareSheet = false`).

The renderer sandbox is an invariant on our side: the engine arguments we pass never contain
`--no-sandbox`, `--disable-gpu-sandbox` or `--single-process`, and `DesktopCefRuntime` checks this
fail-closed before starting CEF (a violation makes the engine fail to initialize and the view
reports `onRendererGone`; no platform adds these switches as a workaround). **However, the OS
renderer sandbox is currently NOT ACTIVE (known accepted risk):** live inspection on macOS arm64
while a view was open showed every CEF helper process — renderer, GPU and utility — launched with
`--no-sandbox`, because upstream JCEF 152 hardcodes `settings.no_sandbox = true` in
`Context::Initialize` (`native/context.cpp`) after reading Java settings, and the Java
`CefSettings` has no field to override it. The helper apps in the shipped CEF bundle are signed by
jcefbuild with the hardened runtime (`flags=0x10000(runtime)`, TeamIdentifier `LJMR2TQRB5`) and
its entitlements, but helper signing does not re-enable the Chromium sandbox; AgiMate itself is
unsigned, not notarized and not App-Sandboxed. Untrusted views and HTML previews therefore
execute in an unsandboxed renderer process with the app user's privileges; the application-level
sandbox above still applies. The risk was accepted on 2026-12-24 to enable the views and HTML
preview, requires a future fix (patched/replacement JCEF), and is tracked with alternative paths
and an acceptance checklist in
`docs/roadmap.md`; no `--no-sandbox` was added by this project and no runtime workaround is used.
On Linux x64 and Windows x64 the renderer-sandbox check is still unverified (see below).

Heavyweight view surfaces are guarded separately from the sandbox. CEF renders through an
OpenGL OSR canvas hosted with Compose `SwingPanel`. Compose 1.13 computes clipped bounds for a
`SwingPanel`, but the heavyweight JOGL canvas still paints its full unclipped bounds and
intercepts clicks — live macOS probes showed a partially scrolled card painting over the fixed
header, and the sessions drawer, image viewer, rename dialog and dropdown menu rendering below
the canvas with their clicks eaten by the page. The interop layer also sits above the Compose
canvas, while menus, popups and dialogs are drawn in the same window below it. The chat
therefore hides inline canvases (`LocalViewSurfaceHidden`) whenever a card is not fully inside
the list viewport or whenever an in-window overlay is open: the sessions drawer, the image
viewer, the rename dialog, and any open header/message/attachment/composer dropdown menu
(`ViewSurfaceOverlayTracker`). A hidden canvas is laid out at zero size, so it neither paints nor
receives clicks, and the same CEF session renders and accepts input again when it is shown;
compressing the live page viewport to 0×0 causes a reflow on hide/show, which is an accepted
trade-off of this mechanism. So a rendered card can always be scrolled fully into the list
viewport, its content height is clamped by the actual `LazyColumn` viewport height (`layoutInfo`
offsets minus content padding, the card header and the row gap) in addition to the 70% window
limit; the clamp follows window resize and the disconnect banner, and the 320 dp minimum shrinks to
the available height when needed. Page-driven `size-changed` reports are ignored while hidden and the card keeps its last
height. A session is not created while its surface is hidden at creation, and after creation
`DesktopSandboxBrowser.start()` waits for `onAfterCreated` and the first surface show
(`notifySurfaceShown`) before loading the URL, because loading into 0×0 before the first show leaves
the canvas black. On navigation
fades (contacts↔chat) the outgoing chat hides its surfaces through the route's
`AnimatedContentScope` transition, because Compose alpha does not apply to the heavyweight
interop layer (the incoming chat is the destination and loads normally). The occlusion probe was
a harness over production components, not a full real-chat/navigation UI pass. The occlusion
guards are implemented, tested and live-verified on macOS. Live macOS results and the remaining
Linux/Windows renderer-sandbox acceptance checks are recorded in `docs/kmp-architecture.md`.

HTML files opened from Files or from a chat attachment are previewed inside the app on desktop
(on Android and iOS the system opens them): the cached file is shown full-screen over the screen
it was opened from (in the wide two-pane layout the contacts column stays visible) in the same
CEF sandbox as views. The preview serves one one-shot document,
`agimateview://preview/document.html`, with no wrapper, no bridge and no injected scripts, strict
`ViewCsp.policy(null)` CSP, navigation and
`file://` denied, no network for URL requests (the WebRTC and DNS prefetch residual channels
above apply here too), and dialogs, popups, downloads, file pickers and permissions denied;
scripts inside the file itself run. Only the single cached file is served: relative local
resources next to the file are not loaded. In chat an open preview counts as an overlay for
`LocalViewSurfaceHidden`, so inline views underneath are hidden; Files has no inline views. The
preview inherits the same accepted risk of the inactive OS renderer sandbox (`docs/roadmap.md`)
and does not change it. "Open in browser" in the preview header is an explicit action only: it
opens the cached file in the system browser after the fail-closed `DesktopExternalActions` guard
(regular non-symlink file without an execute bit, canonical path inside the app cache,
`.html`/`.htm`/`.xhtml`); active content is never sent to the browser automatically, and relative
local resources do not resolve there either. Preview was verified live on macOS arm64 on the
packaged JDK 25 app (chat attachment and Files, inline script, Open in browser, back, clean quit),
and with a temporary security probe over production components (blocked network, navigation,
`file://`, dialogs, popups, downloads and file picker; details in `docs/kmp-architecture.md`). For
live preview checks use the packaged app built with JDK 25 (or a JDK 25 runtime): `:desktopApp:run`
on the Android Studio JBR crashes in JOGL/AppKit (`OSXUtil_DestroyNSWindow0`) when a CEF view or
preview opens — a
known run/JBR issue, not reproduced on the packaged app. **Windows x64 and Linux x64 HTML preview
is NOT VERIFIED** and remains an acceptance blocker, like views.

Desktop data lives in the OS locations: on macOS `~/Library/Application Support/AgiMate`,
`~/Library/Caches/AgiMate` and `~/Downloads/AgiMate`; on Linux `$XDG_DATA_HOME/agimate` (or
`~/.local/share/agimate`), `$XDG_CACHE_HOME/agimate` (or `~/.cache/agimate`) and
`~/Downloads/AgiMate`; on Windows `%APPDATA%\AgiMate`, `%LOCALAPPDATA%\AgiMate\cache` and
`~/Downloads/AgiMate`. Storage directories are owner-only. Files saved to Downloads survive
sign-out; the private cache and the image cache are cleared.

Provider sign-in opens the system browser and returns through a loopback listener on
`http://127.0.0.1:<ephemeral port>/callback?state=…` (RFC 8252). **The backend must allow it:**
the loopback path is configured by `app.oauth.loopback-redirect-paths` (default `/callback` in
`application.yaml`; repeat `/callback` in any environment that overrides it through
`APP_OAUTH_LOOPBACK_REDIRECT_PATHS`). A loopback address in `app.oauth.native-redirect-urls`
fails startup. The backend accepts only `http`, host exactly `127.0.0.1`, an explicit port
1..65535, a configured path, no userinfo or fragment, and a query that is exactly one `state`
of 16..128 characters from `[A-Za-z0-9._~-]`; provider and sign-in errors are redirected to
loopback with a safe `error=…` instead of JSON. Against an older backend without loopback
support, provider sign-in on desktop will not complete: the dynamic loopback address is not
recognised and an error remains a JSON page until the listener times out (10 minutes); password
sign-in, chat and files are unaffected.

The desktop entry point defaults to the prod config (`https://api.agimate.io` /
`https://www.agimate.io`, debug off); the dev config pointing at `http://localhost:8000` and
`http://localhost:3000` is chosen at build time with `AGIMATE_DEV=1` (or `-PagimateDev=true`),
for example `AGIMATE_DEV=1 ./gradlew :desktopApp:run`.

The server address can be changed in Settings in every desktop build: "Use a custom server"
reveals the field, turning it off returns to the configured address. Plain `http://` is accepted,
but the field is highlighted and the warning under it says traffic is unencrypted.

#### Packaging

Packages are built on their own OS only and are unsigned: signing and notarization are a separate
task (Gatekeeper on another Mac is not part of this release, though the package launches on the
build machine).

```
./gradlew :desktopApp:createDistributable  # runnable app image, no installer
./gradlew :desktopApp:packageDmg           # macOS
./gradlew :desktopApp:packageMsi           # Windows
./gradlew :desktopApp:packageDeb           # Linux
```

`jpackage` is part of a full JDK 25. If the Gradle daemon runs on a JDK image without it (for example
the JBR bundled with Android Studio), point the build at a JDK 25 with
`-PagimateJdkHome=/path/to/jdk-25`.

The native CEF bundle for the build OS/architecture is unpacked at build time into
`build/cefAppResources/common/cef` (validating `build_meta.json` against the pinned JCEF tag and
platform and creating `install.lock`) and shipped in the app resources at `resources/cef`. The
native JCEF jar is excluded from the package so the 140 MB tar.gz is not duplicated. The runtime
calls `setSkipInstallation(true)` and works from read-only resources, so the packaged app starts
offline without unpacking or downloading CEF. On macOS the bundle is at
`AgiMate.app/Contents/app/resources/cef`; the layout stays a single `installDir` (signing the
nested helpers in place or moving them to `Contents/Frameworks` is a separate release decision,
see `docs/kmp-architecture.md`).

Acceptance targets are macOS arm64, Windows x64 and Linux x64 (Windows ARM64 and Linux ARM are
not built; macOS x64 has a build path but is not an acceptance target). JCEF OSR renders through
JOGL/OpenGL, so an OpenGL-capable system is required; software GL on Linux is not yet verified.
On macOS arm64 (1.1.4) the DMG is 244.6 MB (233 MiB) and the app image 476 MiB — about 156 MB
more for the DMG and 330 MB more for the app image than the build without CEF (77 MB DMG,
146 MB app). Cold start to the window without opening
a view took 2.5 s online and 0.97 s warm (4.4 s first / 0.9 s second from a read-only DMG offline);
CEF initializes only when a view opens. **Windows x64 and Linux x64 packages have not yet been
built and run in this environment and remain acceptance blockers**; on macOS, typing Cyrillic
inside a view is not delivered by the pinned JCEF build — see `docs/kmp-architecture.md`.

On Linux, JDK 25 `jpackage` derives the DEB `Depends` from the bundled ELF files
(`ldd` + `dpkg -S`), including `libcef.so` and its helper processes; libraries that Chromium
loads dynamically can be added with `-PagimateDebExtraDepends="pkg1,pkg2"` (comma-separated;
passed to `jpackage --linux-package-deps pkg1,pkg2`). This is unverified on Linux here.

On Linux, sign-in and external links open through `xdg-open`, then `gio open`, with
`java.awt.Desktop` as the fallback (`DesktopSystemOpener`), because `Desktop.browse` fails on
some desktop environments; file open/share and "Open in browser" use the same opener. The
`xdg-utils` (or `libglib2.0-bin` for `gio`) package should be installed on the target machine.
On Linux the app also points `TMPDIR` at its private `0700` process temp directory (with a
trailing slash, `setenv` via FFM) before CEF starts: the pinned JCEF 152 otherwise builds the
custom-scheme temp path without a separator and views fail with
`VALIDATION_ERROR_DESERIALIZATION_FAILED` / renderer crash; the shared `/tmp` is not used.

**Renderer sandbox acceptance on Linux and Windows** is still **NOT VERIFIED** and remains an
acceptance blocker — the flags are enabled in code, but views on those targets are not accepted
until these checks run; see also `docs/roadmap.md`:

- **Linux x64:** the DEB must make the renderer sandbox usable: either a root-owned setuid
  `chrome-sandbox` (mode `4755`) or kernel unprivileged user namespaces enabled for the user;
  helpers must keep their executable bit after packaging, DEB `Depends` must cover the bundled
  libraries, and the packaged app must start views without `--no-sandbox`. Verify the renderer
  and GPU helper command lines have no `--no-sandbox`/`--disable-gpu-sandbox` and that the log
  has no sandbox startup errors (for example missing/unconfigured SUID helper or "No usable
  sandbox!"). Because upstream JCEF 152 hardcodes `no_sandbox = true`, this check is expected to
  fail until JCEF is patched/replaced; until then the sandbox is NOT ACTIVE there too (accepted
  risk, `docs/roadmap.md`). If Linux packaging cannot guarantee the sandbox, do not add
  `--no-sandbox`.
- **Windows x64:** launch the MSI app, open a view, and verify the renderer/GPU helper command
  lines contain no `--no-sandbox`/`--disable-gpu-sandbox` and the log has no sandbox errors (the
  same JCEF hardcode applies until fixed).
- **Windows/Linux build hardening (acceptance blockers):** `CefBundleExtractor` silently skips
  unknown tar entry types (including symlinks and PAX/GNU long-name entries) instead of failing
  fast, `restoreExecutableBits` is a silent no-op when no `resources/cef` target is found in the
  app image, and `build_meta.json` is validated by substring match rather than JSON parsing; also
  verify `$TMPDIR`/temp scheme-file path handling on Linux and Windows (see `docs/roadmap.md`).

License texts for the view engine ship in the app resources under `resources/licenses`:
`CEF-LICENSE.txt` (CEF, JCEF and Chromium BSD texts) and `THIRD-PARTY-NOTICES.txt` (jcefmaven
Apache 2.0, JOGL and GlueGen notices). On macOS they are at
`AgiMate.app/Contents/app/resources/licenses`. There is no About screen yet, so those files are
the license source of truth.

macOS `jpackage` rejects an app version whose first number is 0, so earlier `0.x` releases built the
DMG and its `CFBundle` version as `1.0.0` while the app, Android and `BuildInfo` version stayed
`0.x.y` — every `0.x` release produced `AgiMate-1.0.0.dmg`. From `1.0.0` on the versions match.

### iOS

Building for iOS needs macOS with Xcode and an installed iOS Simulator runtime, plus JDK 17 or
newer. The project was verified on Xcode 27.3; the specification minimum is Xcode 26.4. Only
`iosArm64` and `iosSimulatorArm64` targets are declared (no Intel simulator target), so
`iosSimulatorArm64Test` needs an arm64 Mac.

`iosApp` is a thin SwiftUI shell over the static `Shared.framework` built from `:shared`. Open
`iosApp/iosApp.xcodeproj` in Xcode, choose the `iosApp` scheme and a simulator, and Run to debug;
the "Compile Kotlin Framework" build phase runs `./gradlew
:shared:embedAndSignAppleFrameworkForXcode` for you. From the command line, use
`generic/platform=iOS Simulator` rather than a simulator name — the available devices depend on
the installed runtime:

```
./gradlew :shared:iosSimulatorArm64Test             # shared tests on the iOS simulator
./gradlew :shared:compileKotlinIosArm64             # Kotlin/Native compile for device
./gradlew :shared:linkDebugFrameworkIosSimulatorArm64
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
  -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' build CODE_SIGNING_ALLOWED=NO
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Release \
  -sdk iphoneos -destination 'generic/platform=iOS' build CODE_SIGNING_ALLOWED=NO
```

The `ios` job in `.github/workflows/ci.yml` runs on a macOS runner: it checks arm64, Xcode and the
iOS Simulator runtime, compiles and tests the iOS targets and builds the simulator app. Signing
and TestFlight are not part of CI.

On iOS the app supports password sign-in, sign-in by letter, provider sign-in through
`ASWebAuthenticationSession` returning to `agimate://auth`, chat, files (system document picker,
camera on a real device, images saved to Photos and other files to `Documents/AgiMate`, visible in
the Files app), the share sheet, realtime over `centrifuge-swift` 0.11.0, agent views in a
`WKWebView` sandbox, and language selection through `AppleLanguages`. The simulator has no camera,
so the photo picker is not offered there. Push notifications are absent in v1
(`PlatformCapabilities.Ios.push = false`): APNs is a separate project. Universal links are not
used (`appLink = false`). `NSAllowsLocalNetworking` is set in `Info.plist` for all builds; only
the dev config points at localhost. `NSAllowsArbitraryLoads` is not enabled.

The dev config (`http://localhost:8000` / `http://localhost:3000`, with origin override) is chosen
at Gradle build time with `AGIMATE_DEV=1` or `-PagimateDev=true`, as on desktop; prod is the
default. The flag and the version are baked into the generated `IosBuildInfo`; nothing is read
from the environment at runtime.

The version comes from `agimateVersion` in `gradle.properties`. Xcode's "Generate Info.plist"
build phase substitutes it into the gitignored `iosApp/iosApp/Info.plist` from
`iosApp/iosApp/Info.plist.in`, and Gradle does the same for `IosBuildInfo`.

Signing and TestFlight are manual: they need an Apple Developer account (team ID, certificates,
provisioning profiles, App Store Connect credentials), none of which live in this repository.
Unsigned builds (`CODE_SIGNING_ALLOWED=NO`) compile and launch on the simulator, but lack the
application-identifier entitlement, so Keychain writes fail with `-34018` and sign-in needs a
normally signed build launched from Xcode.

### What the repository does not contain: `androidApp/google-services.json`

Notifications travel over two channels, and the second one is FCM. Its project is named not by a
build field but by that file, so without it the build fails:

```
> File google-services.json is missing.
  The Google Services Plugin cannot function without it.
```

That is deliberate: an app silently built without half of its delivery is worse than a build that
stopped and said what it was missing.

There is no secret in the file — it goes into the APK whole — but it is not in git either: it ties
the build to one particular Firebase project, and a fork should have its own. Take it from the
Firebase console: project → "Project settings" → "Your apps" → the Android app with package
`ru.agimate.chat` → "Download google-services.json", and put it in `androidApp/`. One file covers both
flavours — they share an `applicationId`.

To compile and test without a Firebase project at all, copy the stub CI uses —
`cp .github/google-services.stub.json androidApp/google-services.json`. An app built on it has no FCM
channel; the live feed over the WebSocket is unaffected.

### The RuStore push project

The other channel is RuStore, and each flavour names its own project id in `local.properties`:

```
rustore.projectId.dev=...
rustore.projectId.prod=...
```

There is no secret in either — like the Firebase file, the id ends up inside the APK — but it names
*your* console project, so the same rule applies: a fork brings its own. Empty is a working state,
not a breakage: push simply does not come up, and the live feed stays.

One value for both flavours is not offered on purpose. A console project is bound to a package plus
one signing fingerprint, so a shared project leaves whichever build is signed with the other key
without a token — and it says so only in the device log, as `package_id … with pub_key … doesn't
exist`. By the same token a debug-signed build of the `prod` flavour has no project of its own:
that is a known gap, not a misconfiguration.

### Version

The version is set by hand in one place — `agimateVersion` in `gradle.properties` — and it is
semver. All three shells derive from it: Android `versionName`/`versionCode`, the desktop
`packageVersion`/`BuildInfo`, and iOS `Info.plist`/`IosBuildInfo`. `versionCode` is derived from
it, three digits per field: `0.3.1` → `3001`, `1.0.0` → `1000000`. `settings.gradle.kts` validates the format before configuring
projects: major and minor up to 255 (the Windows MSI ceiling in Compose Desktop) and patch up to
999 (the `versionCode` formula). Two numbers side by side drift apart sooner or later — you raise
one and forget the other, and the store tells you about it after the upload.

A store only requires `versionCode` to grow, which is why moving to the formula could lift it from
`3` straight into the thousands. The scheme closes exactly one road: builds split per ABI need free
trailing digits for the variant offset. We do not split, and if we ever do, the fields shift left.

### Release signing

A signing key is the app's identity forever: the store remembers the certificate of the first
upload, and every update has to be signed with the same one. So it lives outside the repository,
and the build takes the path and the passwords from `local.properties`:

```
release.storeFile=/path/to/agimate-mobile-release.jks
release.storePassword=...
release.keyAlias=agimate-chat-android
release.keyPassword=...
```

Without those lines `assembleProdRelease` produces an **unsigned** APK instead of failing: a fork
cannot have our key, and there is no reason to break its build over that — signing can happen
later, with `apksigner`.

The release key's fingerprint is needed in two more places, and without it everything looks like it
works while staying silent: in the RuStore console for the push project (otherwise a release build
gets no token) and in `/.well-known/assetlinks.json`, once App Links come around.

## Languages

The app speaks Russian and English. The base resources —
`shared/src/commonMain/composeResources/values/` — are **English**: they are also the fallback for
any locale without a folder of its own. Russian lives in
`shared/src/commonMain/composeResources/values-ru/`. The backend is built the same way:
`messages.properties` is English, `messages_ru.properties` overrides it.

The language of the base resources is declared in `androidApp/src/main/res/resources.properties`; AGP
builds `localeConfig` out of it, and that is what gives a single app its own language setting on
Android 13+. The `localeFilters` list in `androidApp/build.gradle.kts` cuts the AndroidX translations into
languages we do not have: otherwise a German phone would show German system buttons and everything
of ours in English.

The language can be changed inside the app without touching the phone's. From Android 13 the choice
is kept by the system itself (`LocaleManager`), so it matches the "App language" item in the phone
settings and survives a reinstall; before Android 13 none of that exists, the choice is kept in
SharedPreferences, and the configuration is swapped in `attachBaseContext` of both the application
and the activity — see
[`AppLanguages`](shared/src/androidMain/kotlin/ru/agimate/mobile/core/ui/locale/AppLanguage.kt). That storage is
device-protected: ordinary `SharedPreferences` do not open before the first unlock after a reboot,
and the choice is read on every process start, including one raised by a push on a locked phone.

To add a language: create `shared/src/commonMain/composeResources/values-<code>/strings.xml` next
to the base resources, add the code to `localeFilters` and to `AppLanguage`, and extend
`TranslationParityTest`. That test,
part of `./gradlew :shared:testAndroidHostTest`, keeps the base resources and `values-ru/` in
step; `lintDevDebug` only covers the `androidApp` shell.

There are no strings in the code: text meant for a person lives in resources, and models and view
models carry a [`UiText`](shared/src/commonMain/kotlin/ru/agimate/mobile/core/ui/text/UiText.kt) — an intent to
show a string, resolved on the screen, where the locale is already known. The Russian strings left
in the code are log labels and exception messages, which nobody sees.

**Error text from the server is not translated.** `ApiException.of` shows it as it came: the server
knows things about a refusal that the client cannot — attachment limits with numbers, the reason a
file was rejected. The price is that in an English interface such text appears in the backend's
language. Our own wording is only for the answers where the server said nothing.

So that the backend has a chance to answer in the right language, every API request carries
`Accept-Language`: the chosen language first, the phone's preferences after it by descending weight
— see
[`AcceptLanguagePlugin`](shared/src/commonMain/kotlin/ru/agimate/mobile/core/network/AcceptLanguagePlugin.kt).
The backend does not read it yet — it takes agent notices from `messages*.properties` by the
`agent.response.language` deployment setting — but without the header the language choice stays half
a decision. The file client does not send it: behind a presigned link there is file content, not
text for a person.

## Identity

Colours, radii and durations do not live in the app. The source is the identity repository, from
which `design/dist/AgimateTokens.kt` is copied here into
[`design/`](shared/src/commonMain/kotlin/ru/agimate/mobile/design/AgimateTokens.kt). The file is generated and
never edited by hand: the next generation would overwrite it. A copy rather than a dependency is a
deliberate trade: copying is visible in the diff and cannot break the mobile build at an
unfortunate moment, but it means changing a token is an edit in three repositories. The third one,
the one that gets forgotten, is caught by `tools/check-tokens.sh` (path to the identity repository
in `AGIMATE_IDENTICA`, `../identica` by default).

Exactly one line is changed on the way in: `package`. The identity repository is a shared source
for several platforms and lives in a namespace of its own, and the app has no reason to carry a
second package root for one file. The substitution is mechanical — the check does it too, and
compares everything else — so "never edited by hand" still holds. The check cannot run in CI: the
identity repository is not there, and it would exit green having verified nothing. Run it locally
before touching the theme.

Product code reaches the tokens through the roles in `AgiColors`, `AgiShapes` and `AgiType`, never
directly. Where a role has to hand out a raw number rather than a `Shape` — the message bubble
needs a radius, one of its corners is cut — the role hands out the number.

The app's ground is assembled in
[`Modifier.backdrop()`](shared/src/commonMain/kotlin/ru/agimate/mobile/core/ui/theme/Backdrop.kt): the gradient
underlay and two spots of light from the `accent-glow` and `aurora-tint` tokens. One gradient is not
enough — between its ends there are eleven brightness steps over the full height of the screen, and
the eye does not catch a fall like that without an edge to compare against; on the web it does not
work alone either, the landing page lays glowing layers over it. The centres of the spots are pushed
off the canvas, so there is neither a bright point nor an edge under the text.

The showcase — intro, sign-in, waiting for approval — has a ground of its own,
`Modifier.auroraBackdrop()`: three ellipses with periods of 13, 17 and 21 seconds, rotating rather
than shifting, the periods without a noticeable common multiple. Under the message feed there is
none of that, on purpose: a crawling spot would keep changing the contrast of the text. With
animations turned off in the system, the endless animation never starts.

Product code is entitled only to the roles in
[`AgiColors`](shared/src/commonMain/kotlin/ru/agimate/mobile/core/ui/theme/Color.kt), not to particular paints.
Four of the roles are not in the tokens: bubbles, muted fills and third-plane text — because a brand
book does not cover a messenger, and they are mixed out of the existing roles; `accentText` —
because the turquoise on the dark theme has a contrast of 4.32 against the background, below the
threshold for small type.

The mark is drawn in code —
[`BrandMark`](shared/src/commonMain/kotlin/ru/agimate/mobile/core/ui/components/BrandMark.kt) — with the same
outlines as the reference file in the identity repository. The component takes one paint and derives
the facet from it with alpha: on an accent plate the caller passes white, and there is nothing
lighter than white. The facet is a gradient of its own for each of the four shapes, with the light
always from the top left; turning it is not allowed, the single angle of light is the one thing that
binds the shapes into one object. Below 40 dp the gradient does not read, and the mark is drawn in
one flat paint — that is how the status-bar icon and the monochrome launcher layer are made. Editing
the mark happens in the identity repository, not here.

The app icon is a gradient slab with a warm highlight in the far corner and the white mark, faceted,
on top ([`ic_launcher_background`](androidApp/src/main/res/drawable/ic_launcher_background.xml),
[`ic_launcher_foreground`](androidApp/src/main/res/drawable/ic_launcher_foreground.xml)). It is the only
place where a warm paint reaches into the identity, and it stays under the mark. The paints here are
duplicated as hex: the resource draws the launcher in its own process and cannot reach the tokens.
The dark theme values were taken — it is the primary one in the brand book, and switching the icon
along with the phone's theme is dishonest: people look for it by how it looks.

The type scale is our own: the tokens do not have one, the product lives on the Tailwind scale, and
nobody has yet decided how to reconcile them. The typeface is shared — IBM Plex Sans and Mono,
variable files, licence in [`licenses/`](licenses/IBM-Plex-OFL-1.1.txt).

The theme can be changed in the app settings without touching the phone's. It is applied by
substituting `uiMode` in `attachBaseContext` — not only the palette depends on it but also the
choice of `values-night` resources, which is where the window background comes from. The splash
background stays the system one: it is drawn before the process starts, and with a choice opposite
to the system's a cold start would flash.

## Flavours

| | `dev` | `prod` |
|---|---|---|
| Address | `http://10.0.2.2:8000` | `https://api.agimate.io` |
| Address editable from the UI | yes, in Settings | no |
| Cleartext HTTP | allowed | forbidden |

Both share an `applicationId`, on purpose: two installed copies would claim the same
`agimate://auth` scheme, and coming back from the browser would run into an app chooser.

`api.*` and not `www.*`: `www.agimate.io` serves the site, which sends the request on to a localised
path (a 307 to `/ru/...`) where there is no API — the app used to get a 404 on the profile and show
"not found". The backend's OAuth is set up for that host too: the `redirect_uri` in the answer from
`/user/oauth2/authorization/*` points at `api.agimate.io`.

From the emulator a local stack is reachable at `10.0.2.2`; from a real phone you need to put the
machine's LAN address into the "Server" field on the sign-in screen.

**Signing in through a provider will not work against a local stack.** The OAuth provider redirects
to `{baseUrl}/login/oauth2/code/{provider}`, and no such address is registered with Google or
Yandex. That path is checked on a prod build.

Signing in **with a password** does work against a local stack: there is no browser in it, and
nothing to register with a provider. Registration and "forgot password" run into the stack's mail —
without it both requests answer 503, and the app hides both doors until a restart.

## Where things live

The Compose UI, view models, navigation and platform-independent logic live in
`shared/src/commonMain/kotlin`. Platform implementations of the contracts and the `actual` UI
capabilities live in `shared/src/androidMain/kotlin`, `shared/src/desktopMain/kotlin` and
`shared/src/iosMain/kotlin`; the JVM realtime transport shared by Android and desktop lives in
`shared/src/jvmShared/kotlin`. `androidApp`, `desktopApp` and `iosApp` are thin shells; `iosApp`
also carries the SwiftUI entry point and the `centrifuge-swift` bridge. The split and the rules for
adding code are in [docs/kmp-architecture.md](docs/kmp-architecture.md).

```
core/network/    Ktor client and plugins, the {response}/{error} envelope, a tolerant date parser,
                 origin substitution, Authorization, token refresh on 401
core/auth/       three ways in — a provider with PKCE, a password, a letter; linking
                 a provider to an open account; the token store, single-flight refresh
core/platform/   platform contracts: config, storage, crypto, files, browser, locale,
                 notifications, capabilities
core/files/      download, attachment upload and the file store contract
core/realtime/   Centrifugo orchestration: the personal channel and the conversation channel
core/ui/         theme, colour and typography roles, AgiIcons, shared components
core/onboarding/ the mark that the tour of the app has already been read
core/share/      files out and in: clipboard, "share", saving to shared storage,
                 a camera shot as an attachment
design/         identity tokens: a copy of a generated file, never edited by hand
data/            DTOs, models and repositories: contacts, conversations, messages,
                 files, presets, agents, profile, devices
data/session/    SessionManager and AppSession: session state and the "awaiting approval" gate
feature/         screens and view models: onboarding, login, authmethods, settings, pending,
                 contacts, sessions, chat, files, createagent, views, profile
app/             AppHost, AppController, PlatformDeps, AppGraph — one host shared by all three
                 shells; AndroidBindings/DesktopBindings/IosBindings live in the platform sources
navigation/      the root fork and the graph inside the product
```

## What to know before you change things

Several places look like over-caution, but each of them answers a specific behaviour of the backend.
All of them are covered by tests.

- **A trailing slash is significant.** `GET …/sessions/` and `POST …/sessions` are different routes;
  an extra slash gives a 404 that is easy to read as "no data". The paths are pinned by
  `WebchatApiPathsTest`.
- **Time arrives in four shapes** — with a zone, without one, separated by a space, without
  fractional seconds. `ServerTime` parses it; a zoneless value is taken as UTC.
- **Token refresh is single-threaded.** Five parallel 401s must produce one request to `/refresh`:
  rotation is a conditional write, and the losers get a 409. A network error means a retry with the
  **same** token within a minute, a 403 means signing in again. See `TokenRefresher` and its test.
- **Signing in with a password must announce itself as `NATIVE` in an explicit field in the body.**
  Our `Json` is built with `encodeDefaults = false` and does not serialise a default value, and the
  server reads that silence as "web": the refresh would go into a cookie the app does not have, and
  the body would arrive with a `null`. Hence `@EncodeDefault` on the field and a test that looks at
  the request body itself.
- **Password length is counted in UTF-8 bytes.** The hashing algorithm reads 72 bytes and says
  nothing about the rest: forty Cyrillic letters are already past the edge while looking like a
  short password by character count. See `PasswordRules` and its test.
- **Sign-in and provider linking come back from the browser through the same door.** A parameter
  tells them apart: `code` is a sign-in, `link_proof` is a linking. The linking proof is spent
  immediately on return: its five minutes of life are meant for the trip from the callback to the
  request, not for deliberation.
- **A 403 from control-api is not a sign-out.** For an account with the `GUEST` role, that is how
  any request to `/control` answers, and it means "awaiting approval". Only a 403 on
  `/user/oauth2/refresh` signs you out.
- **Deduplication is by `messageId`.** Delivery is at-least-once, plus your own message comes back
  as an echo — the optimistically shown one collapses into it (`mergeLiveMessage`).
- **A read receipt sends the row `id`, not the `messageId`.** Otherwise a 400.
- **The stop button cancels the session, not the run.** Cancelling a single run would let the next
  one in that conversation's queue start.
- **The contact list is not re-sorted on the client.** The sort key is the server's and cannot be
  reconstructed between pages.

## Coming back from the browser

For now, the `agimate://auth` scheme, and it is temporary rather than merely unpolished: any app on
the device can claim a scheme, and PKCE does not close that hole. PKCE saves a flow the *real* app
started — an intercepted code is useless without the verifier. It gives nothing in a flow the
*attacker* started: the challenge came in their link, the verifier is theirs, and the code that
leaves over the scheme into their app exchanges normally.

An App Link (`https://www.agimate.io/app/auth`) is verified by the domain and cannot be claimed by
another app. The code supports it and a flag turns it on; what that needs from the infrastructure is
in [docs/app-links.md](docs/app-links.md). The server will stop accepting the scheme once installed
copies have had time to update.

Desktop has no custom scheme to claim: it listens on a loopback address for one round (RFC 8252),
and the backend has to allow the loopback path through `app.oauth.loopback-redirect-paths` — see
Desktop above.

On iOS provider sign-in runs in `ASWebAuthenticationSession` with the callback scheme `agimate`,
and the `agimate://auth` callback is delivered by that session's completion (`callbacks`), not by
`onOpenURL`; an `agimate://` link arriving through `onOpenURL` is ignored. The session is opened
only for the configured user API origin and the `/user/oauth2/authorization/<provider>` path with
a single `redirect_to=agimate://auth`, so a view or other link cannot arm it. Universal links are
not used (`appLink = false`).

## What the app does not have, and should not

Integrations and connections, skills, access policies, model choice and keys, agent commands, task
boards, tables, billing, worker settings. If a screen feels incomplete without them, the screen is
about something else.

## Contributing

Issues and pull requests are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md). Security problems go
through the [security policy](https://github.com/AgiMateIo/.github/blob/main/SECURITY.md), not
through an issue.

## License

[Apache 2.0](LICENSE), copyright holder in [NOTICE](NOTICE). Interface icons are Material Symbols
Outlined from [google/material-design-icons](https://github.com/google/material-design-icons),
also licensed under Apache 2.0; see [NOTICE](NOTICE).
