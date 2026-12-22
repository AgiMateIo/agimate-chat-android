package ru.agimate.mobile.core.platform

import kotlin.concurrent.Volatile

/**
 * Видимость iOS-приложения: Swift-оболочка обновляет [visible] по событиям жизненного цикла
 * (`scenePhase`/`didBecomeActive`/`didEnterBackground`).
 *
 * Биндинга на классе нет намеренно: экземпляр создаёт `IosPlatformDeps`, а `IosBindings` отдаёт
 * графу тот же объект через `@Provides`. `@Volatile` нужен, потому что пишет UIKit/SCene-событие,
 * а читает общий код из корутин на других потоках.
 */
class IosAppVisibility : AppVisibility {
    @Volatile
    override var visible: Boolean = true
}
