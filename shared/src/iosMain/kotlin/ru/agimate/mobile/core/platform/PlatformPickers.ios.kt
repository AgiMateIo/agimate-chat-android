@file:OptIn(ExperimentalForeignApi::class)

package ru.agimate.mobile.core.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.writeToFile
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.NSObject
import ru.agimate.mobile.core.files.IosPaths
import ru.agimate.mobile.core.share.IosUploadSource
import ru.agimate.mobile.core.share.iosSourcesFromUrls

/**
 * Системный выбор файлов iOS: `UIDocumentPickerViewController` с копированием выбранного
 * (`asCopy = true`) — файл из чужого провайдера приходит копией в наш контейнер, и читать его
 * можно без доступа к чужому хранилищу.
 *
 * Делегат держится в `remember`: UIKit ссылается на `delegate` слабо, и без сильной ссылки
 * диалог остался бы без ответа. Метаданные (имя, тип, размер) считаются на `Dispatchers.IO`,
 * колбэк на экран возвращается на main — в контексте `rememberCoroutineScope`.
 */
@Composable
actual fun rememberFilePicker(onPicked: (List<UploadSource>) -> Unit): () -> Unit {
    val latest = rememberUpdatedState(onPicked)
    val scope = rememberCoroutineScope()
    val delegate = remember {
        IosDocumentPickerDelegate { urls ->
            scope.launch {
                val sources = withContext(Dispatchers.IO) { iosSourcesFromUrls(urls) }
                if (sources.isNotEmpty()) latest.value(sources)
            }
        }
    }
    return remember(delegate) {
        {
            val picker = UIDocumentPickerViewController(
                forOpeningContentTypes = listOf(UTTypeItem),
                asCopy = true,
            )
            picker.allowsMultipleSelection = true
            picker.delegate = delegate
            presentOnTop(picker)
        }
    }
}

/**
 * Камера iOS через `UIImagePickerController`. `null`, если камеры нет (симулятор): предлагать
 * «сделать фото» тогда нечем.
 *
 * Снимок сохраняется в JPEG в `IosPaths.default().cacheDir/camera/IMG_<uuid>.jpg`: этот каталог
 * чистится `IosFileStore.clear()` при выходе из аккаунта, как `camera/` на Android. Запись идёт
 * на `Dispatchers.IO`, результат возвращается на main. Отмена — не ошибка: `onFailed` не зовётся.
 */
@Composable
actual fun rememberPhotoPicker(
    onFailed: () -> Unit,
    onPhoto: (UploadSource) -> Unit,
): (() -> Unit)? {
    val cameraAvailable = remember {
        UIImagePickerController.isSourceTypeAvailable(
            UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera,
        )
    }
    if (!cameraAvailable) return null

    val latestFailed = rememberUpdatedState(onFailed)
    val latestPhoto = rememberUpdatedState(onPhoto)
    val scope = rememberCoroutineScope()
    val delegate = remember {
        IosCameraPickerDelegate(
            scope = scope,
            onPhoto = { latestPhoto.value(it) },
            onFailed = { latestFailed.value() },
        )
    }
    return remember(delegate) {
        {
            val picker = UIImagePickerController().apply {
                sourceType = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
                this.delegate = delegate
            }
            presentOnTop(picker)
        }
    }
}

/**
 * Пушей на iOS v1 нет (`PlatformCapabilities.Ios.push = false`), поэтому разрешение спрашивать не
 * у кого. Реализация окончательная.
 */
@Composable
actual fun rememberNotificationPermission() = Unit

/**
 * Общего хранилища с отдельным разрешением на iOS нет: сохранение доступно всегда — действие
 * выполняется сразу. Разрешение на добавление в галерею при необходимости спрашивает сам
 * `PhotosLibrarySaver` (Photos add-only). Реализация окончательная.
 */
@Composable
actual fun rememberSaveGate(onDenied: () -> Unit): (() -> Unit) -> Unit = { action -> action() }

/** Делегат `UIDocumentPickerViewController`: отдаёт выбранные адреса уже отфильтрованными. */
private class IosDocumentPickerDelegate(
    private val onPicked: (List<NSURL>) -> Unit,
) : NSObject(), UIDocumentPickerDelegateProtocol {

    override fun documentPicker(
        controller: UIDocumentPickerViewController,
        didPickDocumentsAtURLs: List<*>,
    ) {
        val urls = didPickDocumentsAtURLs.filterIsInstance<NSURL>()
        if (urls.isNotEmpty()) onPicked(urls)
    }
}

/** Делегат `UIImagePickerController`: снимок пишется в `cache/camera` вне главного потока. */
private class IosCameraPickerDelegate(
    private val scope: CoroutineScope,
    private val onPhoto: (UploadSource) -> Unit,
    private val onFailed: () -> Unit,
) : NSObject(), UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {

    override fun imagePickerController(
        picker: UIImagePickerController,
        didFinishPickingMediaWithInfo: Map<Any?, *>,
    ) {
        picker.dismissViewControllerAnimated(true, completion = null)
        val image = didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage
        if (image == null) {
            onFailed()
            return
        }
        val data = UIImageJPEGRepresentation(image, 0.9)
        if (data == null || data.length == 0uL) {
            onFailed()
            return
        }
        scope.launch {
            val source = withContext(Dispatchers.IO) { writeCameraJpeg(data) }
            if (source != null) {
                onPhoto(source)
            } else {
                onFailed()
            }
        }
    }

    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
        picker.dismissViewControllerAnimated(true, completion = null)
    }
}

/** Записывает JPEG в `cache/camera/IMG_<uuid>.jpg`; `null` — записать не удалось. */
private fun writeCameraJpeg(data: NSData): UploadSource? = runCatching {
    val manager = NSFileManager.defaultManager
    val cameraDir = IosPaths.default().cacheDir.URLByAppendingPathComponent(CAMERA_DIR) ?: return null
    val dirPath = cameraDir.path ?: return null
    manager.createDirectoryAtPath(
        dirPath,
        withIntermediateDirectories = true,
        attributes = null,
        error = null,
    )
    val fileUrl = cameraDir.URLByAppendingPathComponent("IMG_${NSUUID().UUIDString}.jpg") ?: return null
    val path = fileUrl.path ?: return null
    if (!data.writeToFile(path, atomically = true)) return null
    IosUploadSource(NSURL.fileURLWithPath(path))
}.getOrNull()

private const val CAMERA_DIR = "camera"
