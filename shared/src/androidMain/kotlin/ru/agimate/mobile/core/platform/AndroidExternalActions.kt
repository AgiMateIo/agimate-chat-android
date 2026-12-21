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
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.file_chooser_share_message
import ru.agimate.mobile.shared.generated.resources.file_clip_label

/**
 * Временная Android-реализация [ExternalActions] на `ClipboardManager` и `Intent`.
 *
 * В текущем UI не подключается: потребители появятся в фазе 4. `Sharing` до тех пор не трогается.
 */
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
}
