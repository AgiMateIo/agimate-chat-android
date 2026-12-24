package ru.agimate.mobile.core.views

import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.cef.CefApp
import org.cef.callback.CefSchemeRegistrar
import ru.agimate.mobile.core.platform.Logger

/**
 * Ленивый контракт [DesktopCefRuntime] без подъёма нативов CEF: отсутствие бандла даёт
 * `Result.failure`, ошибка кэшируется, временный кэш убирается, а регистрация схемы и проверка
 * состояния инициализации ведут себя fail-closed.
 */
class DesktopCefRuntimeTest {

    private object SilentLogger : Logger {
        override fun debug(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String, throwable: Throwable?) = Unit
        override fun error(tag: String, message: String, throwable: Throwable?) = Unit
    }

    private class RecordingRegistrar(private val result: Boolean) : CefSchemeRegistrar {
        var scheme: String? = null
        val flags = mutableListOf<Boolean>()

        override fun addCustomScheme(
            scheme: String,
            standard: Boolean,
            local: Boolean,
            displayIsolated: Boolean,
            secure: Boolean,
            corsEnabled: Boolean,
            cspBypassing: Boolean,
            fetchEnabled: Boolean,
        ): Boolean {
            this.scheme = scheme
            flags += listOf(standard, local, displayIsolated, secure, corsEnabled, cspBypassing, fetchEnabled)
            return result
        }
    }

    @Test
    fun `missing bundle fails lazily and shutdown is safe without engine`() = runTest {
        val resources = Files.createTempDirectory("agimate-no-cef-").toFile()
        try {
            withResourcesDir(resources) {
                val before = cacheDirs()
                val runtime = DesktopCefRuntime.create(SilentLogger)

                val first = runtime.app()
                assertTrue(first.isFailure)
                assertTrue(first.exceptionOrNull()?.message.orEmpty().contains("CEF"))
                assertEquals(before, cacheDirs(), "временный кэш CEF должен удаляться при ошибке")

                // Повтор после ошибки не запускает инициализацию заново.
                assertTrue(runtime.app().isFailure)

                runtime.shutdown()
                runtime.shutdown()
                assertTrue(runtime.awaitShutdown(timeoutMillis = 1_000))
                assertTrue(runtime.app().isFailure)
            }
        } finally {
            resources.deleteRecursively()
        }
    }

    @Test
    fun `shutdown before initialization completes awaiters`() {
        val runtime = DesktopCefRuntime.create(SilentLogger)
        runtime.shutdown()
        assertTrue(runtime.awaitShutdown(timeoutMillis = 1_000))
    }

    @Test
    fun `scheme registration records cef flags and failure`() {
        val registered = AtomicBoolean(false)
        val success = RecordingRegistrar(true)
        registerViewScheme(success, registered)
        assertTrue(registered.get())
        assertEquals(ViewHostAddress.SCHEME, success.scheme)
        assertEquals(
            listOf(true, false, false, true, false, false, false),
            success.flags,
        )

        val failedFlag = AtomicBoolean(true)
        val failure = RecordingRegistrar(false)
        registerViewScheme(failure, failedFlag)
        assertFalse(failedFlag.get(), "false от addCustomScheme должен помечать схему незарегистрированной")
    }

    @Test
    fun `initialization failure covers state and scheme registration`() {
        assertNull(cefInitializationFailure(CefApp.CefAppState.INITIALIZED, schemeRegistered = true))
        assertTrue(
            cefInitializationFailure(CefApp.CefAppState.INITIALIZATION_FAILED, schemeRegistered = true)
                .orEmpty()
                .contains("INITIALIZATION_FAILED"),
        )
        assertTrue(cefInitializationFailure(CefApp.CefAppState.NEW, schemeRegistered = true) != null)
        assertTrue(
            cefInitializationFailure(CefApp.CefAppState.INITIALIZED, schemeRegistered = false)
                .orEmpty()
                .contains(ViewHostAddress.SCHEME),
        )
    }

    @Test
    fun `our cef arguments never contain forbidden sandbox switches`() {
        assertNull(sandboxArgumentsFailure(DesktopCefRuntime.CEF_ARGS))
        assertTrue(DesktopCefRuntime.CEF_ARGS.isNotEmpty())
        // Без --no-first-run Chromium 152 на Linux завершается с кодом 28 (EULA refused).
        assertTrue("--no-first-run" in DesktopCefRuntime.CEF_ARGS)
        assertEquals(
            listOf("--ozone-platform=x11", "--use-gl=angle", "--use-angle=swiftshader-webgl"),
            DesktopCefRuntime.LINUX_CEF_ARGS,
        )
        assertNull(sandboxArgumentsFailure(DesktopCefRuntime.CEF_ARGS + DesktopCefRuntime.LINUX_CEF_ARGS))
        assertEquals(
            listOf("--no-sandbox", "--disable-gpu-sandbox", "--single-process"),
            FORBIDDEN_SANDBOX_SWITCHES,
        )
        for (switch in FORBIDDEN_SANDBOX_SWITCHES) {
            val failure = sandboxArgumentsFailure(
                DesktopCefRuntime.CEF_ARGS + switch,
            )
            assertTrue(failure != null, "должен отклонить $switch")
            assertTrue(failure.orEmpty().contains(switch), "сообщение называет переключатель")
        }
        // Формы со значением и другой регистр тоже отклоняются: Chromium читает их так же.
        for (arg in listOf("--no-sandbox=true", "--NO-SANDBOX", "--disable-gpu-sandbox=1", "--Single-Process")) {
            assertTrue(sandboxArgumentsFailure(listOf(arg)) != null, "должен отклонить $arg")
        }
        // Похожие, но не отключающие песочницу переключатели не считаются нарушением.
        assertNull(sandboxArgumentsFailure(listOf("--no-sandboxing", "--disable-gpu-sandbox-foo", "--enable-features=X")))
    }

    @Test
    fun `bundle resolves only an existing cef directory`() = runTest {
        val resources = Files.createTempDirectory("agimate-bundle-").toFile()
        try {
            withResourcesDir(resources) {
                assertNull(DesktopCefBundle.installDir())
                val cef = File(resources, "cef")
                assertTrue(cef.mkdir())
                assertEquals(cef.absoluteFile, DesktopCefBundle.installDir()?.absoluteFile)
            }
        } finally {
            resources.deleteRecursively()
        }
    }

    @Test
    fun `bundle is absent when resources property is not set`() {
        val property = "compose.application.resources.dir"
        val previous = System.getProperty(property)
        try {
            System.clearProperty(property)
            assertNull(DesktopCefBundle.installDir())
        } finally {
            if (previous != null) System.setProperty(property, previous) else System.clearProperty(property)
        }
    }

    private fun cacheDirs(): Set<String> {
        val tmp = File(System.getProperty("java.io.tmpdir"))
        return tmp.listFiles { file -> file.isDirectory && file.name.startsWith("agimate-cef-") }
            ?.map { it.name }
            ?.toSet()
            ?: emptySet()
    }

    private suspend fun withResourcesDir(dir: File, block: suspend () -> Unit) {
        val property = "compose.application.resources.dir"
        val previous = System.getProperty(property)
        try {
            System.setProperty(property, dir.absolutePath)
            block()
        } finally {
            if (previous != null) System.setProperty(property, previous) else System.clearProperty(property)
        }
    }
}
