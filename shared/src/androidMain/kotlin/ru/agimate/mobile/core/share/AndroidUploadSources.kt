package ru.agimate.mobile.core.share

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ru.agimate.mobile.core.di.ApplicationContext
import ru.agimate.mobile.core.platform.UploadSource

/**
 * Платформенная фабрика [UploadSource] поверх `content://`-адресов.
 *
 * `ChatViewModel` держит `Uri` в границе Android, а общий `AttachmentUploader` получает уже
 * источник без платформенного адреса: `Context` и `android.net.Uri` в `commonMain` не попадают.
 */
@SingleIn(AppScope::class)
class AndroidUploadSources @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    fun source(uri: Uri): UploadSource = UriUploadSource(context, uri)
}
