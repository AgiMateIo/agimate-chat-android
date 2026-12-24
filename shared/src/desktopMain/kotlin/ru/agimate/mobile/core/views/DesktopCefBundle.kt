package ru.agimate.mobile.core.views

import java.io.File

/**
 * Расположение распакованного нативного бандла CEF в ресурсах приложения.
 *
 * Сборка кладёт бандл в `common/cef` ресурсов, и в установщике он лежит по тому же пути
 * (`$APPDIR/resources/cef`); `CefAppBuilder.setSkipInstallation(true)` читает его оттуда без
 * распаковки и сетевых скачиваний. В dev-режиме `:desktopApp:run` свойство указывает на временный
 * каталог `prepareAppResources`, куда бандл тоже попадает.
 *
 * Поиск ленивый и ничего не бросает: при отсутствии бандла окно приложения всё равно стартует, а
 * ошибка всплывёт при открытии вью как `Result.failure` из [DesktopCefRuntime.app].
 */
internal object DesktopCefBundle {

    /** Каталог бандла JCEF или `null`, если ресурсы не заданы или каталога нет на диске. */
    fun installDir(): File? {
        val resources = System.getProperty(RESOURCES_DIR_PROPERTY)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return File(resources, CEF_DIR_NAME).takeIf { it.isDirectory }
    }

    private const val RESOURCES_DIR_PROPERTY = "compose.application.resources.dir"
    private const val CEF_DIR_NAME = "cef"
}
