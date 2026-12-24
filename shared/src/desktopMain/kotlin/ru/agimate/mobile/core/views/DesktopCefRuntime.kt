package ru.agimate.mobile.core.views

import androidx.compose.runtime.staticCompositionLocalOf
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.friwi.jcefmaven.CefAppBuilder
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter
import org.cef.CefApp
import org.cef.CefSettings
import org.cef.callback.CefSchemeRegistrar
import ru.agimate.mobile.core.platform.Logger

/**
 * Доступ desktop-композиции к рантайму CEF. `null` — движок не создан (тесты и другие платформы);
 * desktop-хост берёт runtime отсюда и не обращается к глобальному синглтону.
 */
val LocalDesktopCefRuntime = staticCompositionLocalOf<DesktopCefRuntime?> { null }

/**
 * Один на процесс владелец [CefApp] для desktop-вью.
 *
 * Создаётся в `desktopApp/Main.kt` и ничего не поднимает до первого вызова [app]: тяжёлая
 * инициализация CEF (нативные библиотеки, `N_Initialize`, дочерние процессы) выполняется лениво
 * при первом показе вью или HTML-файла, а не при старте окна. В настройках CEF отключены
 * background networking, spellcheck, серверный autofill и компонентные обновления; удалённый
 * DevTools закрыт (`remote_debugging_port = 0`), а `openDevTools` не вызывается.
 *
 * Публичный API не содержит типов JCEF: `:desktopApp` знает только [create] и [shutdown], а
 * адаптеры движка живут внутри `desktopMain`. [app] подтверждает нативную инициализацию пробным
 * клиентом и возвращает ошибку (с записью в лог и очисткой временного кэша), если CEF не перешёл в
 * `INITIALIZED` или не зарегистрировал свою схему; успех и ошибка кэшируются, чтобы повторный
 * показ вью не зацикливал инициализацию. [shutdown] освобождает [CefApp] ровно один раз и удаляет
 * временный `root_cache_path` процесса.
 *
 * [onBeforeTerminate] — системное завершение приложения (на macOS `Cmd+Q`): JCEF зовёт его на EDT
 * до собственной остановки. `true` означает «приложение само завершит процесс штатным
 * [shutdown]» и отменяет стандартный `dispose()` JCEF; `false` оставляет стандартное поведение.
 * Так `Cmd+Q` проходит тот же путь очистки, что и закрытие окна.
 */
class DesktopCefRuntime private constructor(
    internal val logger: Logger,
    private val onBeforeTerminate: () -> Boolean = { false },
) {

    /** Одиночный запуск инициализации: параллельные запросы ждут один результат. */
    private val mutex = Mutex()

    private val stateLock = Any()

    /** Исход инициализации (успех или ошибка); меняется под [stateLock]. */
    @Volatile
    private var outcome: Result<CefApp>? = null

    /** Временный `root_cache_path` процесса; удаляется вместе с остановкой движка. */
    private var cacheDir: File? = null

    private var stopped = false

    /**
     * Гарантирует инициализированный CEF и возвращает закэшированный [CefApp] или ошибку.
     *
     * При первом вызове на IO-диспетчере создаёт `CefApp`, запускает `N_Initialize` пробным
     * `CefClient` на EDT и проверяет `CefAppState.INITIALIZED` и регистрацию схемы
     * [ViewHostAddress.SCHEME]. Только после этого исход считается успешным: последующие
     * `CefClient` и браузеры создаются уже в инициализированном движке. Инициализация не
     * отменяется вместе с экраном, который её запросил: иначе уже поднятый движок остался бы без
     * владельца и не был бы освобождён при выходе.
     */
    internal suspend fun app(): Result<CefApp> {
        outcome?.let { return it }
        return mutex.withLock {
            outcome?.let { return@withLock it }
            if (synchronized(stateLock) { stopped }) {
                return@withLock Result.failure(IllegalStateException("CEF-рантайм уже остановлен"))
            }
            withContext(Dispatchers.IO + NonCancellable) {
                init()
            }
        }
    }

    /**
     * Освобождает движок и удаляет временный кэш. Повторный вызов безопасен, как и вызов до
     * первой инициализации; вызывать лучше после снятия композиции, чтобы не блокировать UI.
     */
    fun shutdown() {
        val cached: Result<CefApp>?
        val dir: File?
        synchronized(stateLock) {
            if (stopped) return
            stopped = true
            cached = outcome
            dir = cacheDir
            outcome = null
            cacheDir = null
        }
        val cefApp = cached?.getOrNull() ?: return
        if (dir == null) {
            cefApp.dispose()
        } else {
            disposeApp(cefApp, dir)
        }
    }

    private fun init(): Result<CefApp> {
        val dir = try {
            Files.createTempDirectory(CACHE_DIR_PREFIX).toFile()
        } catch (throwable: Throwable) {
            logger.error(TAG, "Не удалось создать временный каталог CEF", throwable)
            val failure = Result.failure<CefApp>(throwable)
            synchronized(stateLock) {
                if (!stopped) outcome = failure
            }
            return failure
        }
        val schemeRegistered = AtomicBoolean(false)
        var builtApp: CefApp? = null
        val result = try {
            val cefApp = buildApp(dir, schemeRegistered)
            builtApp = cefApp
            // build() только создаёт CefApp в состоянии NEW; N_Initialize запускается первым
            // createClient(), поэтому подтверждаем нативную инициализацию здесь, а не в браузере.
            verifyNativeInitialization(cefApp, schemeRegistered)
            Result.success(cefApp)
        } catch (throwable: Throwable) {
            logger.error(TAG, "Не удалось инициализировать CEF", throwable)
            // Частично поднятый движок гасим до удаления его кэша (disposeApp сам чистит каталог).
            builtApp?.let { disposeApp(it, dir) } ?: dir.deleteRecursively()
            Result.failure(throwable)
        }
        val stopAfterInit = synchronized(stateLock) {
            if (stopped) {
                true
            } else {
                if (result.isSuccess) cacheDir = dir
                outcome = result
                false
            }
        }
        if (stopAfterInit) {
            // shutdown() пришёл, пока движок поднимался: гасим его и чистим кэш сами.
            result.getOrNull()?.let { disposeApp(it, dir) }
            if (result.isFailure) dir.deleteRecursively()
            return Result.failure(IllegalStateException("CEF-рантайм уже остановлен"))
        }
        return result
    }

    private fun buildApp(dir: File, schemeRegistered: AtomicBoolean): CefApp {
        val installDir = DesktopCefBundle.installDir()
            ?: error("Каталог CEF не найден: бандл не распакован в ресурсы приложения")
        val builder = CefAppBuilder().apply {
            setSkipInstallation(true)
            setInstallDir(installDir)
            addJcefArgs(*JCEF_ARGS)
            getCefSettings().apply {
                // OSR-рендер через JOGL GLCanvas; кэш Chromium — во временном каталоге процесса.
                windowless_rendering_enabled = true
                root_cache_path = dir.absolutePath
                log_severity = CefSettings.LogSeverity.LOGSEVERITY_WARNING
                // Удалённый DevTools закрыт явно (0 — значение по умолчанию); локальный DevTools
                // недоступен: openDevTools не вызывается, расширения и PDF-плагин отключены.
                remote_debugging_port = 0
            }
            setAppHandler(object : MavenCefAppHandlerAdapter() {
                override fun onRegisterCustomSchemes(registrar: CefSchemeRegistrar) {
                    registerViewScheme(registrar, schemeRegistered)
                }

                override fun onBeforeTerminate(): Boolean = this@DesktopCefRuntime.onBeforeTerminate()
            })
        }
        return builder.build()
    }

    /**
     * Запускает `N_Initialize` (первым `createClient()`) и проверяет, что движок готов.
     *
     * Пробный клиент создаётся и освобождается на EDT — так JCEF сам запускает инициализацию, а
     * `CefClient` не остаётся в `CefApp.clients_` до первого настоящего браузера.
     */
    private fun verifyNativeInitialization(cefApp: CefApp, schemeRegistered: AtomicBoolean) {
        if (SwingUtilities.isEventDispatchThread()) {
            verifyNativeInitializationOnEdt(cefApp, schemeRegistered)
            return
        }
        var failure: Throwable? = null
        try {
            SwingUtilities.invokeAndWait {
                try {
                    verifyNativeInitializationOnEdt(cefApp, schemeRegistered)
                } catch (throwable: Throwable) {
                    failure = throwable
                }
            }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Инициализация CEF прервана", interrupted)
        } catch (invocation: InvocationTargetException) {
            throw IllegalStateException("Инициализация CEF упала в EDT", invocation)
        }
        failure?.let { throw it }
    }

    private fun verifyNativeInitializationOnEdt(cefApp: CefApp, schemeRegistered: AtomicBoolean) {
        val probe = cefApp.createClient()
        try {
            val failure = cefInitializationFailure(CefApp.getState(), schemeRegistered.get())
            if (failure != null) throw IllegalStateException(failure)
        } finally {
            probe.dispose()
        }
    }

    /**
     * Гасит [CefApp] и ждёт фактической остановки CEF перед удалением каталога кэша.
     *
     * `CefApp.dispose()` сам асинхронный: окончательный `N_Shutdown` выполняется позже (на EDT и
     * на главном потоке macOS), поэтому перед удалением ждём состояния `TERMINATED` с пределом 5 с —
     * на Windows Chromium ещё держит файлы кэша, а удалять каталог из-под него нельзя; при активной
     * вью остановка нагруженных helper-процессов иногда занимает больше 2 с. На EDT
     * ждать нельзя (остановка CEF на части ОС сама идёт через EDT), поэтому там уборка уходит в
     * отдельный фоновый поток.
     */
    private fun disposeApp(cefApp: CefApp, dir: File) {
        cefApp.dispose()
        if (SwingUtilities.isEventDispatchThread()) {
            Thread({ finishCleanup(dir) }, CLEANUP_THREAD_NAME).apply {
                isDaemon = true
                start()
            }
            return
        }
        finishCleanup(dir)
    }

    private fun finishCleanup(dir: File) {
        awaitCefTerminated()
        deleteCache(dir)
    }

    private fun awaitCefTerminated() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SHUTDOWN_WAIT_SECONDS)
        while (CefApp.getState() == CefApp.CefAppState.SHUTTING_DOWN) {
            if (System.nanoTime() >= deadline) {
                logger.warn(TAG, "CEF не завершился за $SHUTDOWN_WAIT_SECONDS с")
                return
            }
            try {
                Thread.sleep(SHUTDOWN_POLL_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun deleteCache(dir: File) {
        if (!dir.exists()) return
        val deleted = dir.deleteRecursively()
        if (!deleted && dir.exists()) {
            logger.warn(TAG, "Не удалось удалить временный кэш CEF: ${dir.path}")
        }
    }

    companion object {
        /** Фабрика без CEF-типов в сигнатуре: `:desktopApp` создаёт runtime не зная о JCEF. */
        fun create(
            logger: Logger,
            onBeforeTerminate: () -> Boolean = { false },
        ): DesktopCefRuntime = DesktopCefRuntime(logger, onBeforeTerminate)

        private const val TAG = "DesktopCef"
        private const val CACHE_DIR_PREFIX = "agimate-cef-"
        private const val SHUTDOWN_WAIT_SECONDS = 5L
        private const val SHUTDOWN_POLL_MILLIS = 10L
        private const val CLEANUP_THREAD_NAME = "cef-cache-cleanup"

        private val JCEF_ARGS = arrayOf(
            "--disable-background-networking",
            "--disable-component-update",
            "--disable-sync",
            "--disable-extensions",
            "--disable-spell-checking",
            "--disable-pdf-extension",
            // Автозаполнение форм не общается с сервером Chromium; локальные данные в
            // неперсистентном контексте всё равно не накапливаются.
            "--disable-features=AutofillServerCommunication",
        )
    }
}

/**
 * Регистрирует схему документов вью во всех процессах CEF.
 *
 * Результат `addCustomScheme` сохраняется в [schemeRegistered]: без схемы вью и предпросмотр не
 * загрузятся, поэтому [DesktopCefRuntime.app] обязан вернуть ошибку, а не продолжать с движком,
 * где схема молча отсутствует.
 */
internal fun registerViewScheme(registrar: CefSchemeRegistrar, schemeRegistered: AtomicBoolean) {
    val registered = registrar.addCustomScheme(
        ViewHostAddress.SCHEME,
        true, // standard
        false, // local
        false, // displayIsolated
        true, // secure
        false, // corsEnabled
        false, // cspBypassing
        false, // fetchEnabled
    )
    schemeRegistered.set(registered)
}

/**
 * Причина, по которой инициализация CEF считается неуспешной, или `null`, если движок готов.
 */
internal fun cefInitializationFailure(
    state: CefApp.CefAppState,
    schemeRegistered: Boolean,
): String? = when {
    state != CefApp.CefAppState.INITIALIZED -> "CEF не инициализировался: состояние $state"
    !schemeRegistered -> "Не удалось зарегистрировать схему ${ViewHostAddress.SCHEME}"
    else -> null
}
