# Contributing to AgiMate for Android

Thanks for taking the time. Issues and pull requests are welcome.

## Setup

Android Studio, or the Gradle wrapper and a JDK 17 or newer (Gradle fetches its own daemon
toolchain, 25, which includes `jpackage`). The build needs the Android SDK with platform 37 and
targets `minSdk 26`.

```bash
./gradlew assembleDevDebug     # points at a local backend
./gradlew assembleProdDebug    # points at https://api.agimate.io
./gradlew :desktopApp:run      # desktop window with the shared Compose UI (prod config)
AGIMATE_DEV=1 ./gradlew :desktopApp:run  # desktop against local backend and site
./gradlew :desktopApp:compileKotlin
./gradlew :desktopApp:createDistributable  # runnable desktop app image
./gradlew :desktopApp:packageDmg  # macOS DMG (packageMsi on Windows, packageDeb on Linux)
./gradlew :shared:verifyCommonPurity  # commonMain must not import platform packages
./gradlew :shared:desktopTest  # common tests on a JVM without Android
./gradlew :shared:testAndroidHostTest # common tests + Android-host tests, including translation parity
./gradlew lintDevDebug         # lint on the androidApp shell
```

The `:shared` module keeps the Compose UI, view models, navigation and platform-independent logic
in `commonMain`; Android and desktop implementations of the platform contracts and the `actual` UI
capabilities live in `androidMain` and `desktopMain`. `androidApp` and `desktopApp` are thin
shells. Read [docs/kmp-architecture.md](docs/kmp-architecture.md) before adding a platform
contract, a string, a screen, or logic to an already migrated layer.

The desktop application is a finished target: the window opens the shared Compose UI and supports
password sign-in and provider sign-in, chat, files, the system file picker, realtime and settings.
Push notifications, views and camera capture are intentionally absent on desktop and hidden by
`PlatformCapabilities.Desktop`. The `desktopMain` implementations are permanent and live next to
their Android counterparts; the Centrifuge realtime transport shared by Android and desktop sits
in `shared/src/jvmShared/kotlin`. The desktop app uses the prod config by default; pass
`AGIMATE_DEV=1` (or `-PagimateDev=true`) at build time for the local backend and site — the flag is
baked into the generated `BuildInfo` at configuration time and is not read at runtime.

Native packages are built on their own OS only (`:desktopApp:packageDmg` on macOS, `:desktopApp:packageMsi`
on Windows, `:desktopApp:packageDeb` on Linux), and are unsigned; signing and notarization are a
separate task. `:desktopApp:createDistributable` builds a runnable app image without an installer.

Provider sign-in on desktop returns through a loopback listener (`http://127.0.0.1:<port>/callback`),
so the backend needs `app.oauth.loopback-redirect-paths` to include `/callback` (the default in
`application.yaml`; repeat it where `APP_OAUTH_LOOPBACK_REDIRECT_PATHS` is overridden), plus error
redirects to loopback. A loopback address in `app.oauth.native-redirect-urls` fails startup. Until
the backend supports loopback, provider sign-in on desktop does not complete against it; password
sign-in, chat and files are unaffected.

The app is a client: it needs a running AgiMate backend
([agimate-backend](https://github.com/AgiMateIo/agimate-backend)) to talk to. The `dev`
flavour takes the server address from a field on the sign-in screen, so a local stack
works — with one exception spelled out in the README: signing in through a provider needs
a registered redirect URI and will not work locally.

### Building without a Firebase project

The build refuses to start without `androidApp/google-services.json`, on purpose — an app
silently built without half its notification delivery is worse than a build that stops and
says what is missing. To compile and test without a Firebase project of your own, copy the
stub CI uses:

```bash
cp .github/google-services.stub.json androidApp/google-services.json
```

An app built on the stub has no FCM channel. It still runs, and the live feed still
arrives over the WebSocket — push is the second channel, not the only one. For real
notifications, put your own file in place; the README says where to get it.

## The backend contract is the contract

[`docs/android-app-spec.md`](docs/android-app-spec.md) is authoritative — the README only
points at it. A change to what the app sends or accepts belongs in that document in the
same pull request, and usually in the backend as well.

Before changing anything in `core/network` or `core/auth`, read the list under **What to
know before you change things** in the README. Every item there is a backend behaviour
that looks like over-caution in the code, and every one of them is covered by a test.

## The language of the repository

Code comments and everything under `docs/` are in **Russian**. The README, this file, and
commit subjects and bodies are in **English**. The split is deliberate: the reasoning
lives next to the code, written in the language it was thought in, while everything a
person meets on the way in — the front page, the history, the contract with contributors —
stays readable to anyone who lands here from outside.

User-facing text never goes in the code. It lives in
`shared/src/commonMain/composeResources/values/` (English, also the fallback for any locale
without its own folder) and `shared/src/commonMain/composeResources/values-ru/` — except
`app_name`, which stays in `androidApp/src/main/res/values/`; models and view models carry a
`UiText` instead of a string. `TranslationParityTest` in `:shared:testAndroidHostTest` keeps the
two languages in step; `MissingTranslation` in `lintDevDebug` covers only the `androidApp` shell.

## Commits

```
<type>: <object> — <delta>
```

The type is one of `feat`, `fix`, `refactor`, `perf`, `test`, `docs`, `chore`. Feature or
refactor is decided by whether the change is **visible from outside** — to a person, to
the API, to an agent — not by how much code moved. The object is a noun and comes first:
the thing someone will grep the history for, not a verb. The delta is the result, not the
action (`per-purpose priority lists instead of a provider default model`, not `fix
provider models`); a replacement reads as "A instead of B".

Up to 72 characters, no trailing period, lower case after the colon, no scope in brackets
— name the area in words instead (`agent wizard`, `chat attachments`). A `+` in the
subject means the commit should be split. A body is optional: two to four bullets on *why
this way*, never a list of files.

The first thirty or so commits predate this convention and are not an example to follow.

## Contributor License Agreement

Contributors sign the
[CLA](https://github.com/AgiMateIo/agimate-backend/blob/master/CLA.md) once, on their
first pull request, by replying to a bot comment. One signature covers every AgiMate
repository.

## Security

Found a security problem? Do not open an issue — follow the
[security policy](https://github.com/AgiMateIo/.github/blob/main/SECURITY.md).
