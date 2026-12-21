package ru.agimate.mobile.core.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import org.jetbrains.compose.resources.getString
import ru.agimate.mobile.core.di.ApplicationContext
import ru.agimate.mobile.core.share.AndroidCachedFile
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.file_chooser_open_file
import ru.agimate.mobile.shared.generated.resources.file_chooser_share_file
import ru.agimate.mobile.shared.generated.resources.file_chooser_share_message
import ru.agimate.mobile.shared.generated.resources.file_clip_label

/** Временная Android-реализация [ExternalActions] на `ClipboardManager` и `Intent`. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidExternalActions @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : ExternalActions {

    override val clipboardConfirmsItself: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    override suspend fun copyText(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val label = getString(Res.string.file_clip_label)
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    override suspend fun shareText(text: String) {
        val chooser = Intent.createChooser(
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text),
            getString(Res.string.file_chooser_share_message),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    override suspend fun openUrl(url: String): Boolean {
        if (!isSafeHttpsUrl(url)) return false
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override suspend fun openFile(file: CachedFile, mime: String?) {
        val uri = (file as? AndroidCachedFile)?.uri ?: return
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime ?: ANY_TYPE)
            .grantRead(uri)
        launchChooser(view, getString(Res.string.file_chooser_open_file))
    }

    override suspend fun shareFile(file: CachedFile, mime: String?) {
        val uri = (file as? AndroidCachedFile)?.uri ?: return
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime ?: ANY_TYPE)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .grantRead(uri)
        launchChooser(send, getString(Res.string.file_chooser_share_file))
    }

    /**
     * Файл из нашего кэша чужому приложению не принадлежит, и без явного права на чтение оно
     * получит по этому адресу отказ. Право едет и на самом интенте, и на диалоге выбора: до
     * выбранного приложения флаги доезжают именно через диалог.
     *
     * `clipData` — не про буфер обмена: часть приложений забирает вложение оттуда, и без него
     * право на чтение до них не доходит.
     */
    private fun Intent.grantRead(uri: Uri): Intent = apply {
        clipData = ClipData.newRawUri("", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /**
     * Всегда через диалог выбора: приложения, умеющего открыть этот тип, может не найтись вовсе, и
     * тогда диалог честно скажет об этом, а прямой запуск свалился бы исключением.
     *
     * Запуск идёт из ViewModel, с контекстом приложения, поэтому `NEW_TASK` обязателен. Ошибка
     * запуска не роняет экран: некому открыть — просто ничего не происходит.
     */
    private fun launchChooser(intent: Intent, title: String) {
        val chooser = Intent.createChooser(intent, title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }
    }

    private companion object {
        const val ANY_TYPE = "*/*"
    }
}
