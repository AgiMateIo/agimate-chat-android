package ru.agimate.mobile.core.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * Текст для человека, ещё не превращённый в строку.
 *
 * Сообщения об ошибках и коротких событиях рождаются во ViewModel и в слое данных, а язык там
 * неизвестен: `Context` туда не протащить, не притащив вместе с ним утёкшую Activity и Android в
 * классы, которые сегодня чистый Kotlin. Поэтому наружу едет не строка, а намерение показать
 * строку, и разворачивается оно на экране — там, где локаль уже выбрана системой.
 *
 * Второй повод — сервер. Часть текста приходит готовой из ответа, переводить её нечем и не нам;
 * [Raw] — честное признание этого, а не лазейка.
 */
@Immutable
sealed interface UiText {

    /** Готовая строка снаружи: текст ошибки от сервера, имя файла, название провайдера. */
    @Immutable
    data class Raw(val value: String) : UiText

    /** Строка из ресурсов. Аргументы подставляются при развороте, уже с нужным языком. */
    @Immutable
    data class Res(val resource: StringResource, val args: List<Any> = emptyList()) : UiText
}

/** Короткая запись [UiText.Res]: `uiText(Res.string.error_offline)`. */
fun uiText(resource: StringResource, vararg args: Any): UiText = UiText.Res(resource, args.toList())

/** Обёртка над готовой строкой. Отдельным именем — чтобы `Raw` в коде бросался в глаза. */
fun uiText(value: String): UiText = UiText.Raw(value)

/**
 * Аргументом строки бывает другая строка из ресурсов — название провайдера в «%s привязан»,
 * например. Вложенный [UiText] разворачивается тем же контекстом, а не подставляется как есть:
 * иначе в тексте оказалось бы `UiText.Res(...)`.
 */
@Composable
fun UiText.resolve(): String = when (this) {
    is UiText.Raw -> value
    is UiText.Res -> stringResource(
        resource,
        *args.map { if (it is UiText) it.resolve() else it }.toTypedArray(),
    )
}

/** То же, что [resolve], но для не-composable поверхностей: уведомления, шаринг, системные сервисы. */
suspend fun UiText.resolveText(): String = when (this) {
    is UiText.Raw -> value
    is UiText.Res -> getString(
        resource,
        *args.map { if (it is UiText) it.resolveText() else it }.toTypedArray(),
    )
}
