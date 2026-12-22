@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.platform

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.QuickLook.QLPreviewController
import platform.QuickLook.QLPreviewControllerDataSourceProtocol
import platform.QuickLook.QLPreviewItemProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIPasteboard
import platform.darwin.NSInteger
import platform.darwin.NSObject
import ru.agimate.mobile.core.files.IosCachedFile

/**
 * iOS-реализация [ExternalActions] на системных механизмах UIKit: буфер обмена
 * (`UIPasteboard`), share sheet (`UIActivityViewController`), открытие ссылки
 * (`UIApplication.openURL`) и просмотр файла (`QLPreviewController`).
 *
 * [clipboardConfirmsItself] = `false`: iOS не показывает своего подтверждения копирования, поэтому
 * общий UI показывает своё.
 *
 * `openFile` открывает файл в QuickLook, а не через `UIApplication.open`: URL файла из песочницы
 * приложения чужому приложению не принадлежит и без копии/share не откроется. QuickLook читает
 * URL внутри нашего процесса, поэтому ни копия, ни `FileProvider`-права не нужны. `shareFile`
 * отдаёт кэшированный URL в `UIActivityViewController` — система сама даёт выбранному
 * приложению временный доступ к файлу. Отсутствующий файл молча пропускается: запуск не должен
 * ронять экран.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IosExternalActions @Inject constructor() : ExternalActions {

    override val clipboardConfirmsItself: Boolean = false

    /**
     * Источник данных QuickLook держится в свойстве до следующего открытия: `dataSource`
     * у `QLPreviewController` слабая ссылка, и без сильной ссылки контроллер останется без
     * данных сразу после создания.
     */
    private var previewDataSource: IosPreviewDataSource? = null

    override suspend fun copyText(text: String) {
        withContext(Dispatchers.Main) {
            UIPasteboard.generalPasteboard.string = text
        }
    }

    override suspend fun shareText(text: String) {
        withContext(Dispatchers.Main) {
            runCatching { presentActivityItems(listOf(text)) }
        }
    }

    override suspend fun openUrl(url: String): Boolean {
        if (!isSafeHttpsUrl(url)) return false
        val target = NSURL.URLWithString(url) ?: return false
        return try {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { continuation ->
                    UIApplication.sharedApplication.openURL(
                        target,
                        options = emptyMap<Any?, Any>(),
                        completionHandler = { success ->
                            if (continuation.isActive) continuation.resume(success)
                        },
                    )
                }
            }
        } catch (_: CancellationException) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun openFile(file: CachedFile, mime: String?) {
        val cached = file as? IosCachedFile ?: return
        if (!fileExists(cached)) return
        withContext(Dispatchers.Main) {
            runCatching {
                val source = IosPreviewDataSource(cached.url)
                previewDataSource = source
                val preview = QLPreviewController()
                preview.dataSource = source
                // QuickLook сам показывает кнопку закрытия в модальной презентации, поэтому
                // оборачивать в UINavigationController не нужно.
                presentOnTop(preview)
            }
        }
    }

    override suspend fun shareFile(file: CachedFile, mime: String?) {
        val cached = file as? IosCachedFile ?: return
        if (!fileExists(cached)) return
        withContext(Dispatchers.Main) {
            runCatching { presentActivityItems(listOf(cached.url)) }
        }
    }

    private fun fileExists(cached: IosCachedFile): Boolean {
        val path = cached.url.path ?: return false
        return NSFileManager.defaultManager.fileExistsAtPath(path)
    }
}

/** Источник одного файла для QuickLook. */
private class IosPreviewDataSource(private val url: NSURL) :
    NSObject(), QLPreviewControllerDataSourceProtocol {

    override fun numberOfPreviewItemsInPreviewController(controller: QLPreviewController): NSInteger = 1

    override fun previewController(
        controller: QLPreviewController,
        previewItemAtIndex: NSInteger,
    ): QLPreviewItemProtocol = IosPreviewItem(url)
}

/** Элемент предпросмотра: `NSURL` и заголовок с именем файла. */
private class IosPreviewItem(private val url: NSURL) : NSObject(), QLPreviewItemProtocol {
    override fun previewItemURL(): NSURL? = url
    override fun previewItemTitle(): String? = url.lastPathComponent
}
