package ru.agimate.mobile.core.views

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.ValueLayout

/**
 * Нормализует `TMPDIR` для JCEF на Linux: путь обязан заканчиваться `/`.
 *
 * В закреплённой сборке JCEF 152 `util::GetTempFileName` (`native/util_posix.cpp`) склеивает
 * каталог из `CefGetPath(PK_DIR_TEMP)` с именем файла без разделителя, если `TMPDIR` задан без
 * завершающего слеша (обычный `/tmp`). Файл регистрации custom scheme уезжает в `/tmpjcef-p…`,
 * а не в `/tmp/jcef-p…`; запись в корень не удаётся, helper-процессы не получают схему
 * `agimateview://` и падают с `VALIDATION_ERROR_DESERIALIZATION_FAILED` / SIGSEGV.
 *
 * Поэтому на Linux до инициализации CEF выставляем `TMPDIR` с завершающим слешем (пустое
 * значение заменяется на `/tmp/`). `setenv` вызывается через FFM, потому что среды процесса
 * из Java штатно менять нельзя; от него же наследуют helper-процессы Chromium.
 */
internal fun prepareJcefTempDirForLinux(
    osName: String = System.getProperty("os.name").orEmpty(),
    current: String? = System.getenv("TMPDIR"),
    setEnv: (String, String) -> Boolean = ::setNativeEnv,
): Boolean {
    if (!osName.lowercase().contains("linux")) return true
    val target = normalizedJcefTempDir(current)
    if (current == target) return true
    return setEnv(TMPDIR_ENV, target)
}

internal fun normalizedJcefTempDir(current: String?): String {
    val base = current?.takeIf { it.isNotBlank() } ?: DEFAULT_TMP_DIR
    return if (base.endsWith('/')) base else "$base/"
}

internal fun setNativeEnv(name: String, value: String): Boolean = runCatching {
    val linker = Linker.nativeLinker()
    val setenv = linker.downcallHandle(
        linker.defaultLookup().find("setenv").orElseThrow(),
        FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT,
        ),
    )
    Arena.ofConfined().use { arena ->
        val nameSegment = arena.allocateFrom(name)
        val valueSegment = arena.allocateFrom(value)
        (setenv.invoke(nameSegment, valueSegment, 1) as Int) == 0
    }
}.getOrDefault(false)

private const val TMPDIR_ENV = "TMPDIR"
private const val DEFAULT_TMP_DIR = "/tmp"
