package ru.agimate.mobile.core.platform

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import ru.agimate.mobile.core.share.UriUploadSource
import ru.agimate.mobile.core.share.rememberPhotoCapture

@Composable
actual fun rememberFilePicker(onPicked: (List<UploadSource>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val picked by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) picked(uris.map { UriUploadSource(appContext, it) })
    }
    return remember(context, launcher) {
        { launcher.launch(arrayOf("*/*")) }
    }
}

@Composable
actual fun rememberPhotoPicker(
    onFailed: () -> Unit,
    onPhoto: (UploadSource) -> Unit,
): (() -> Unit)? {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val photo by rememberUpdatedState(onPhoto)
    return rememberPhotoCapture(
        onFailed = onFailed,
        onPhoto = { uri -> photo(UriUploadSource(appContext, uri)) },
    )
}

/**
 * Разрешение на уведомления спрашивается при входе в продукт, а не на старте приложения: на экране
 * входа человеку ещё нечего уведомлять, и вопрос без контекста собирает отказы.
 *
 * Повторно за запуск не спрашиваем; дальше ограничивает система — после двух отказов она диалог
 * больше не показывает, и настойчивость всё равно ничего не даст.
 */
@Composable
actual fun rememberNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Отказ — это ответ: уведомления просто не показываются. */ }

    var asked by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (asked) return@LaunchedEffect
        asked = true
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * Пропуск к общей памяти телефона.
 *
 * С Android 10 сохранять свои файлы в галерею и «Загрузки» можно без разрешений вовсе — там это
 * делается через MediaStore. До Android 10 общая память была обычными каталогами, и без
 * `WRITE_EXTERNAL_STORAGE` запись не удастся; разрешение спрашивается в момент, когда человек уже
 * нажал «Сохранить», — тогда вопрос понятен без объяснений.
 *
 * Возвращает обёртку: `save { viewModel.save(file) }` сам решит, спросить сперва или сохранять
 * сразу.
 */
@Composable
actual fun rememberSaveGate(onDenied: () -> Unit): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val denied by rememberUpdatedState(onDenied)

    // Действие переживает диалог разрешения: пока он на экране, сохранять нечего и некуда.
    val pending = remember { mutableStateOf<(() -> Unit)?>(null) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pending.value
        pending.value = null
        if (granted) action?.invoke() else denied()
    }

    // Обёртка запоминается: она едет в колбэки экрана, и новая на каждую перерисовку заставляла бы
    // перерисовываться всё, что её держит.
    return remember(context, launcher) { { action: () -> Unit ->
        val allowed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        if (allowed) {
            action()
        } else {
            pending.value = action
            launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    } }
}
