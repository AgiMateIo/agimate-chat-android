package ru.agimate.mobile.core.views

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.ValueLayout

/**
 * Выставляет `TMPDIR` на приватный каталог процесса для JCEF на Linux: путь обязан заканчиваться `/`.
 *
 * В закреплённой сборке JCEF 152 `util::GetTempFileName` (`native/util_posix.cpp`) склеивает
 * каталог из `CefGetPath(PK_DIR_TEMP)` с именем файла без разделителя, если `TMPDIR` задан без
 * завершающего слеша (обычный `/tmp`). Файл регистрации custom scheme уезжает в `/tmpjcef-p…`,
 * а не в `/tmp/jcef-p…`; запись в корень не удаётся, helper-процессы не получают схему
 * `agimateview://` и падают с `VALIDATION_ERROR_DESERIALIZATION_FAILED` / SIGSEGV.
 *
 * Каталог создаёт вызывающий код через `Files.createTempDirectory` (на POSIX — `0700`, владелец
 * только текущий пользователь), а не общий `/tmp`: предсказуемый файл
 * `jcef-p<pid>_scheme.tmp` в world-writable каталоге можно подменить симлинком (CWE-377).
 * `setenv` вызывается через FFM, потому что среды процесса из Java штатно менять нельзя;
 * переменную наследуют helper-процессы Chromium.
 *
 * Возвращает `true` вне Linux (менять нечего) и при успешном `setenv` на Linux.
 */
internal fun prepareJcefTempDirForLinux(
    tempDir: String,
    osName: String = System.getProperty("os.name").orEmpty(),
    setEnv: (String, String) -> Boolean = ::setNativeEnv,
): Boolean {
    if (!osName.lowercase().contains("linux")) return true
    return setEnv(TMPDIR_ENV, withTrailingSlash(tempDir))
}

internal fun withTrailingSlash(path: String): String =
    if (path.endsWith('/')) path else "$path/"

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
