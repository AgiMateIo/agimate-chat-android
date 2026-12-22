package ru.agimate.mobile.core.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import ru.agimate.mobile.app.IosPlatformDeps
import ru.agimate.mobile.app.PlatformDeps
import ru.agimate.mobile.core.auth.IosOAuthCoordinator
import ru.agimate.mobile.core.auth.IosWebAuthSession
import ru.agimate.mobile.core.files.IosPaths
import ru.agimate.mobile.core.files.IosPhotoSaver
import ru.agimate.mobile.core.files.PhotosLibrarySaver
import ru.agimate.mobile.core.platform.AppConfig
import ru.agimate.mobile.core.platform.AppVisibility
import ru.agimate.mobile.core.platform.IosKeyStore
import ru.agimate.mobile.core.platform.IosUrlOpener
import ru.agimate.mobile.core.platform.KeychainIosKeyStore
import ru.agimate.mobile.core.platform.UiApplicationUrlOpener
import ru.agimate.mobile.core.realtime.IosRealtimeTransport
import ru.agimate.mobile.core.realtime.RealtimeTransportFactory

/**
 * Связывает вход графа [PlatformDeps] с конфигурацией сборки и Swift-оболочкой iOS.
 *
 * Остальные платформенные контракты iOS поставляются `@ContributesBinding`-реализациями из
 * `iosMain`; явные `@Provides` здесь нужны только там, где одного супертипа мало.
 *
 * `AppVisibility` намеренно через `@Provides`: Swift-оболочка получает тот же экземпляр из
 * [IosPlatformDeps.visibility], что воткнут в граф, и обновляет его при входе в фон и возврате.
 * Для `IosKeyStore` тоже явный провайдер: `IosSecretCipher` зависит от интерфейса, а не от
 * конкретного `KeychainIosKeyStore`, и конструктор шифра не подставляет реализацию по умолчанию.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object IosBindings {
    @Provides
    fun appConfig(deps: PlatformDeps): AppConfig = deps.config

    @Provides
    fun realtimeTransportFactory(
        deps: PlatformDeps,
        @ApplicationScope scope: CoroutineScope,
    ): RealtimeTransportFactory = RealtimeTransportFactory {
        IosRealtimeTransport((deps as IosPlatformDeps).realtimeBridgeFactory.create(), scope)
    }

    @Provides
    @SingleIn(AppScope::class)
    fun appVisibility(deps: PlatformDeps): AppVisibility = (deps as IosPlatformDeps).visibility

    @Provides
    @SingleIn(AppScope::class)
    fun iosKeyStore(): IosKeyStore = KeychainIosKeyStore()

    /**
     * Один координатор на приложение: OAuth-круг (`openRound`/`closeRound`/`callbacks`) и запуск
     * системной веб-сессии должны смотреть на одну текущую сессию. `Dispatchers.Main` нужен
     * `ASWebAuthenticationSession.start`, а `allowInsecure` берётся из dev-флага конфига.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun iosOAuthCoordinator(deps: PlatformDeps): IosOAuthCoordinator = IosOAuthCoordinator(
        sessionFactory = { IosWebAuthSession() },
        mainDispatcher = Dispatchers.Main,
        allowInsecure = (deps as IosPlatformDeps).config.allowOriginOverride,
    )

    @Provides
    fun iosUrlOpener(): IosUrlOpener = UiApplicationUrlOpener()

    /**
     * Каталоги файловых хранилищ iOS: оба нужны [ru.agimate.mobile.core.files.IosFileStore] и
     * пикеру камеры (`cache/camera`). В `@Inject`-конструкторе не подставляются — Metro не любит
     * значения по умолчанию, поэтому провайдер явный, как `DesktopPaths` на desktop.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun iosPaths(): IosPaths = IosPaths.default()

    /** Галерея Photos (add-only) для сохранения картинок из `IosFileStore.save`. */
    @Provides
    @SingleIn(AppScope::class)
    fun iosPhotoSaver(): IosPhotoSaver = PhotosLibrarySaver()
}
