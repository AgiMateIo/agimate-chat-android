package ru.agimate.mobile.core.views

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ru.agimate.mobile.core.files.DesktopCachedFile
import ru.agimate.mobile.core.platform.CachedFile

/**
 * Desktop-хост HTML-предпросмотра на CEF.
 *
 * Отдельный одноразовый документ `agimateview://preview/document.html` на той же песочнице, что и
 * вью: собственный неперсистентный контекст, строгий CSP, сеть и навигация отключены, диалоги,
 * popup'ы, скачивания и файловый пикер запрещены. Ни обёртки, ни моста, ни внедрённых скриптов
 * здесь нет: страница — сам файл пользователя.
 *
 * Движок и браузер поднимаются в эффекте: пока их нет, хост рисует фон темы, а при неподходящем
 * файле, отсутствии движка, отказе инициализации или падении renderer'а ровно один раз сообщает
 * [onFailed] (не из тела композиции), чтобы экран показал ошибку с повтором. Ошибка создания
 * браузера после успешного `app()` тоже перехватывается и не вылетает из композиции. Загрузка
 * идёт через [DesktopCefSurface]: `DesktopSandboxBrowser.start` откладывает её до `onAfterCreated` и первого
 * показа поверхности. Лямбда [onFailed] читается через `rememberUpdatedState`, чтобы рекомпозиция
 * не пересоздавала браузер и не сжигала одноразовую выдачу файла.
 */
@Composable
actual fun PlatformHtmlPreview(
    file: CachedFile,
    background: Color,
    modifier: Modifier,
    onFailed: () -> Unit,
) {
    // CompositionLocal читается в композиции; ключи эффектов ниже фиксируют один и тот же runtime.
    val runtime = LocalDesktopCefRuntime.current
    val scope = rememberCoroutineScope()
    val currentOnFailed = rememberUpdatedState(onFailed)

    // Один guard на хост: неподходящий файл, ошибка движка, создания браузера и падение
    // renderer'а сообщаются вызывающему ровно один раз. Из фонового потока CEF колбэк
    // переносится на UI-поток.
    val failureReported = remember(file, runtime) { AtomicBoolean(false) }
    val reportFailedOnce: () -> Unit = remember(file, runtime) {
        {
            if (failureReported.compareAndSet(false, true)) {
                if (SwingUtilities.isEventDispatchThread()) {
                    currentOnFailed.value()
                } else {
                    scope.launch { currentOnFailed.value() }
                }
            }
        }
    }

    // Файл отдаёт ответчик: проверки (обычный, не симлинк, HTML-расширение) живут в нём.
    val responder = remember(file) {
        DesktopHtmlPreviewResponder(file = { (file as? DesktopCachedFile)?.file })
    }
    DisposableEffect(responder) {
        onDispose { responder.release() }
    }

    val browserState = remember(runtime, responder) { mutableStateOf<DesktopSandboxBrowser?>(null) }
    val browser = browserState.value
    // Ключ — сам холдер, а не его значение: эффект не пересоздаётся при появлении браузера, а
    // читает актуальное значение при уходе из композиции (в том числе до перерисовки после start).
    DisposableEffect(browserState) {
        onDispose { browserState.value?.close() }
    }

    LaunchedEffect(runtime, responder) {
        if (failureReported.get() || browserState.value != null) return@LaunchedEffect
        // Проверяем файл до поднятия движка: иначе ответчик вернул бы пустой 403 без ошибки и
        // повтора в оверлее.
        val cached = file as? DesktopCachedFile
        if (cached == null || !isPreviewDocumentFile(cached.file)) {
            reportFailedOnce()
            return@LaunchedEffect
        }
        val activeRuntime = runtime
        if (activeRuntime == null) {
            reportFailedOnce()
            return@LaunchedEffect
        }
        var created: DesktopSandboxBrowser? = null
        try {
            val app = activeRuntime.app().getOrThrow()
            val newBrowser = DesktopSandboxBrowser(
                app = app,
                config = DesktopSandboxBrowser.Config(
                    scheme = ViewHostAddress.SCHEME,
                    host = DesktopHtmlPreviewAddress.HOST,
                    policy = ViewCsp.policy(null),
                    navigation = ViewNavigationRule(
                        ownHost = DesktopHtmlPreviewAddress.HOST,
                        allowExternalLinks = false,
                    ),
                    serve = responder::respond,
                    onExternalLink = {},
                    onRendererGone = reportFailedOnce,
                    background = background,
                ),
                logger = activeRuntime.logger,
            )
            created = newBrowser
            if (failureReported.get()) {
                newBrowser.close()
                return@LaunchedEffect
            }
            newBrowser.start(DesktopHtmlPreviewAddress.URL)
            if (failureReported.get()) {
                newBrowser.close()
                return@LaunchedEffect
            }
            browserState.value = newBrowser
        } catch (cancelled: CancellationException) {
            created?.close()
            throw cancelled
        } catch (error: Throwable) {
            created?.close()
            activeRuntime.logger.error(TAG, "Не удалось запустить предпросмотр HTML", error)
            reportFailedOnce()
        }
    }

    val active = browser
    if (active == null) {
        Box(modifier.background(background))
        return
    }
    DesktopCefSurface(
        browser = active,
        modifier = modifier.background(background),
    )
}

private const val TAG = "DesktopCef"
