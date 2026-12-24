package ru.agimate.mobile.core.views

import androidx.compose.runtime.staticCompositionLocalOf
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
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
import ru.agimate.mobile.core.platform.DesktopSystemOpener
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
 * временный `root_cache_path` процесса. Если [shutdown] пришёл во время первой инициализации,
 * инициализация сама гасит частично поднятый движок и чистит каталог (вне EDT [shutdown] ждёт
 * этого, а на EDT ожидание вынесено в [awaitShutdown], чтобы не заблокировать поток, которого ждёт
 * `invokeAndWait` инициализации).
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

    /** Первая инициализация выполняется прямо сейчас; [shutdown] должен дождаться её уборки. */
    private var initInProgress = false

    /** Завершена очистка после [shutdown] (включая уборку прерванной инициализации). */
    private val termination = CountDownLatch(1)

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
            val start = synchronized(stateLock) {
                if (stopped) {
                    false
                } else {
                    initInProgress = true
                    true
                }
            }
            if (!start) {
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
     *
     * Вне EDT, если идёт первая инициализация, ждёт её завершения и уборки (чтобы `exitProcess`
     * не оборвал её посреди очистки). На EDT не блокирует: ожидание доступно через [awaitShutdown].
     */
    fun shutdown() {
        val cached: Result<CefApp>?
        val dir: File?
        val initRunning: Boolean
        synchronized(stateLock) {
            if (stopped) return
            stopped = true
            cached = outcome
            dir = cacheDir
            initRunning = initInProgress
            outcome = null
            cacheDir = null
        }
        if (initRunning) {
            // init() увидит stopped и сам погасит движок/удалит каталог в ветке stopAfterInit.
            if (!SwingUtilities.isEventDispatchThread() && !awaitShutdown()) {
                logger.warn(TAG, "Не дождались уборки прерванной инициализации CEF")
            }
            return
        }
        val cefApp = cached?.getOrNull()
        if (cefApp == null) {
            termination.countDown()
            return
        }
        if (dir == null) {
            try {
                cefApp.dispose()
            } finally {
                termination.countDown()
            }
        } else {
            disposeApp(cefApp, dir)
        }
    }

    /**
     * Ждёт завершения очистки после [shutdown]: остановки CEF и удаления временного кэша, в том
     * числе после прерванной первой инициализации. Возвращает `false`, если [timeoutMillis] вышло.
     * На EDT вызывать нельзя, пока идёт инициализация: она сама может ждать EDT в `invokeAndWait`.
     */
    fun awaitShutdown(timeoutMillis: Long = SHUTDOWN_TIMEOUT_MILLIS): Boolean =
        termination.await(timeoutMillis, TimeUnit.MILLISECONDS)

    private fun init(): Result<CefApp> {
        val dir = try {
            Files.createTempDirectory(CACHE_DIR_PREFIX).toFile()
        } catch (throwable: Throwable) {
            logger.error(TAG, "Не удалось создать временный каталог CEF", throwable)
            val failure = Result.failure<CefApp>(throwable)
            val stoppedNow = synchronized(stateLock) {
                initInProgress = false
                if (stopped) {
                    true
                } else {
                    outcome = failure
                    false
                }
            }
            if (stoppedNow) termination.countDown()
            return failure
        }
        if (synchronized(stateLock) { stopped }) {
            // shutdown() успел между записью initInProgress и созданием каталога: не поднимаем
            // движок вовсе, сразу чистим каталог и отпускаем ожидающего.
            dir.deleteRecursively()
            synchronized(stateLock) { initInProgress = false }
            termination.countDown()
            return Result.failure(IllegalStateException("CEF-рантайм уже остановлен"))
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
                initInProgress = false
                false
            }
        }
        if (stopAfterInit) {
            // shutdown() пришёл, пока движок поднимался: гасим его и чистим кэш сами, затем
            // отпускаем shutdown()/awaitShutdown().
            try {
                val cefApp = result.getOrNull()
                if (cefApp != null) {
                    disposeApp(cefApp, dir)
                } else {
                    dir.deleteRecursively()
                }
            } finally {
                synchronized(stateLock) { initInProgress = false }
                termination.countDown()
            }
            return Result.failure(IllegalStateException("CEF-рантайм уже остановлен"))
        }
        return result
    }

    private fun buildApp(dir: File, schemeRegistered: AtomicBoolean): CefApp {
        // Наши аргументы не должны отключать renderer sandbox (fail closed: init вернёт ошибку,
        // хост — onRendererGone). Важный факт: upstream JCEF 152 в Context::Initialize сам
        // жёстко ставит settings.no_sandbox = true, поэтому helper'ы всё равно запускаются с
        // --no-sandbox; эта проверка защищает только от добавления обходных флагов нами и не
        // делает песочницу активной (принятый риск; см. docs/roadmap.md и docs/kmp-architecture.md).
        sandboxArgumentsFailure(CEF_ARGS)?.let { error(it) }
        val installDir = DesktopCefBundle.installDir()
            ?: error("Каталог CEF не найден: бандл не распакован в ресурсы приложения")
        val builder = CefAppBuilder().apply {
            setSkipInstallation(true)
            setInstallDir(installDir)
            addJcefArgs(*CEF_ARGS.toTypedArray())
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
        var cleanupAsync = false
        try {
            cefApp.dispose()
            if (SwingUtilities.isEventDispatchThread()) {
                Thread({
                    try {
                        finishCleanup(dir)
                    } finally {
                        termination.countDown()
                    }
                }, CLEANUP_THREAD_NAME).apply {
                    isDaemon = true
                    start()
                }
                cleanupAsync = true
                return
            }
            finishCleanup(dir)
        } finally {
            if (!cleanupAsync) termination.countDown()
        }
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
        ): DesktopCefRuntime {
            // На Linux до инициализации CEF: JCEF 152 теряет custom scheme, если TMPDIR без слеша.
            if (!prepareJcefTempDirForLinux()) {
                logger.warn(TAG, "Не удалось выставить TMPDIR со слешем для JCEF")
            }
            return DesktopCefRuntime(logger, onBeforeTerminate)
        }

        private const val TAG = "DesktopCef"
        private const val CACHE_DIR_PREFIX = "agimate-cef-"
        private const val SHUTDOWN_WAIT_SECONDS = 5L
        private const val SHUTDOWN_POLL_MILLIS = 10L
        private const val SHUTDOWN_TIMEOUT_MILLIS = 15_000L
        private const val CLEANUP_THREAD_NAME = "cef-cache-cleanup"

        /**
         * Linux-переключатели Chromium для JCEF OSR.
         *
         * AWT/JOGL-канвас на Linux работает через X11/XWayland, поэтому Chromium принудительно
         * переводится на X11. Аппаратный ANGLE (gl-egl/GLX) на части драйверов роняет GPU или
         * renderer процесс (`TS_PROCESS_CRASHED`, SIGSEGV 139); `swiftshader-webgl` переводит
         * композитор в программный режим (SwiftShader только для WebGL), так что вью и
         * HTML-предпросмотр не зависят от драйвера OpenGL.
         */
        internal val LINUX_CEF_ARGS: List<String> = listOf(
            "--ozone-platform=x11",
            "--use-gl=angle",
            "--use-angle=swiftshader-webgl",
        )

        /**
         * Аргументы JCEF/Chromium. В них нет отключающих renderer sandbox переключателей —
         * это проверяет [sandboxArgumentsFailure] в [buildApp]; тест в `DesktopCefRuntimeTest`
         * фиксирует инвариант.
         */
        internal val CEF_ARGS: List<String> = buildList {
            addAll(
                listOf(
                    // Chromium 151+ на Linux требует принять EULA при первом запуске в пустом
                    // профиле и без этого завершается с CHROME_RESULT_CODE_EULA_REFUSED (28),
                    // поэтому CEF не инициализируется; --no-first-run отключает first-run поток.
                    "--no-first-run",
                    "--disable-background-networking",
                    "--disable-component-update",
                    "--disable-sync",
                    "--disable-extensions",
                    "--disable-spell-checking",
                    "--disable-pdf-extension",
                    // Автозаполнение форм не общается с сервером Chromium; локальные данные в
                    // неперсистентном контексте всё равно не накапливаются.
                    "--disable-features=AutofillServerCommunication",
                ),
            )
            if (DesktopSystemOpener.isLinuxOs()) addAll(LINUX_CEF_ARGS)
        }
    }
}

/**
 * Переключатели Chromium, отключающие renderer sandbox или запускающие renderer в процессе
 * браузера. Их нельзя добавлять в аргументы JCEF ни на одной платформе: без песочницы
 * недоверенный HTML получает права процесса приложения. Проверка ловит только наши аргументы;
 * сам JCEF 152 жёстко выставляет `settings.no_sandbox = true` (принятый риск, см.
 * `docs/roadmap.md`).
 */
internal val FORBIDDEN_SANDBOX_SWITCHES: List<String> = listOf(
    "--no-sandbox",
    "--disable-gpu-sandbox",
    "--single-process",
)

/**
 * Причина, по которой список аргументов CEF нарушает инвариант renderer sandbox, или `null`.
 *
 * Сравнение без учёта регистра и значения после `=`; аргумент проверяется целиком до `=`, чтобы
 * `--no-sandboxing` не считался запрещённым, а `--no-sandbox=true` — считался.
 */
internal fun sandboxArgumentsFailure(args: Iterable<String>): String? {
    val forbidden = args.firstOrNull { arg ->
        val name = arg.substringBefore('=').trim().lowercase()
        name in FORBIDDEN_SANDBOX_SWITCHES
    } ?: return null
    return "Аргументы CEF отключают renderer sandbox: $forbidden"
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
