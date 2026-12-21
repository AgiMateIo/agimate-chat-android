package ru.agimate.mobile.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.Font
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.ibm_plex_mono_var
import ru.agimate.mobile.shared.generated.resources.ibm_plex_sans_var
import ru.agimate.mobile.shared.generated.resources.ibm_plex_sans_var_italic

/**
 * Одно семейство на всё, моноширинный — на данные: идентификаторы, время, объёмы. Моноширинный
 * здесь не украшение — продукт показывает много машинных значений, и они должны выстраиваться в
 * колонку.
 *
 * Файлы переменные: одна ось `wght` покрывает все нужные веса вместо четырёх статических
 * начертаний. Вебу этот путь закрыт — там переход на Plex стоил роста предзагрузки с 51 до 166 КБ
 * ровно потому, что шрифт непеременный; у нас minSdk 26, и оси работают начиная с него.
 *
 * Кириллица обязательна и в файлах есть: русский — основная локаль продукта, и подгружать её
 * отдельно, как это было на вебе, здесь неоткуда.
 *
 * Шрифт берётся из Compose Resources: загрузка асинхронная, поэтому `Font` — `@Composable`, а
 * собранные из него семейства запоминаются, чтобы не пересоздавать их на каждый рекомпозицию.
 */
@Composable
private fun plexSans(weight: FontWeight, italic: Boolean = false) = Font(
    resource = if (italic) Res.font.ibm_plex_sans_var_italic else Res.font.ibm_plex_sans_var,
    weight = weight,
    style = if (italic) FontStyle.Italic else FontStyle.Normal,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

@Composable
private fun plexMono(weight: FontWeight) = Font(
    resource = Res.font.ibm_plex_mono_var,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

/**
 * Настоящий курсив, а не синтетический наклон: разметка чата курсив использует, и подставленный
 * наклон был бы виден.
 */
@Composable
fun rememberPlexSans(): FontFamily {
    val normal = plexSans(FontWeight.Normal)
    val medium = plexSans(FontWeight.Medium)
    val semiBold = plexSans(FontWeight.SemiBold)
    val normalItalic = plexSans(FontWeight.Normal, italic = true)
    val mediumItalic = plexSans(FontWeight.Medium, italic = true)
    val semiBoldItalic = plexSans(FontWeight.SemiBold, italic = true)
    return remember(normal, medium, semiBold, normalItalic, mediumItalic, semiBoldItalic) {
        FontFamily(normal, medium, semiBold, normalItalic, mediumItalic, semiBoldItalic)
    }
}

@Composable
fun rememberPlexMono(): FontFamily {
    val normal = plexMono(FontWeight.Normal)
    val medium = plexMono(FontWeight.Medium)
    return remember(normal, medium) {
        FontFamily(normal, medium)
    }
}

/**
 * Шкала намеренно короткая: у мессенджера мало разных ролей текста, а лишние размеры разъезжаются
 * между экранами. Межстрочные интервалы плотнее материаловских — список контактов должен вмещать
 * больше строк без ощущения тесноты.
 *
 * Размеры задаёт мобильная сторона: шрифтовой шкалы в токенах айдентики нет — продукт живёт на
 * шкале Tailwind, у мобильных своя, и свести их пока никто не решал.
 */
@Immutable
data class AgiTypography(
    /** Заголовок экрана. */
    val title: TextStyle,
    /** Имя в строке списка, заголовок секции. */
    val subtitle: TextStyle,
    /** Основной текст — сообщения, описания. */
    val body: TextStyle,
    /** Превью последнего сообщения, подписи. */
    val secondary: TextStyle,
    /** Время, счётчики, мелкие метки. */
    val caption: TextStyle,
    /** Надписи на кнопках. */
    val action: TextStyle,
    /** Моноширинный — код внутри markdown. */
    val mono: TextStyle,
)

private val trim = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

@Composable
fun rememberAgiTypography(): AgiTypography {
    val sans = rememberPlexSans()
    val mono = rememberPlexMono()
    return remember(sans, mono) { agiTypography(sans, mono) }
}

private fun agiTypography(sans: FontFamily, mono: FontFamily): AgiTypography = AgiTypography(
    title = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
        lineHeightStyle = trim,
    ),
    subtitle = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.1).sp,
        lineHeightStyle = trim,
    ),
    body = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 23.sp,
        lineHeightStyle = trim,
    ),
    secondary = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        lineHeightStyle = trim,
    ),
    caption = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        lineHeightStyle = trim,
    ),
    action = TextStyle(
        fontFamily = sans,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 20.sp,
        lineHeightStyle = trim,
    ),
    mono = TextStyle(
        fontFamily = mono,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        lineHeightStyle = trim,
    ),
)

/**
 * Шрифт для компонентов material3 — меню, диалогов, полей. Свои стили до них не доходят, а
 * дефолтная шкала Material собрана на системной гарнитуре; без этой подмены половина интерфейса
 * набралась бы не тем шрифтом, который объявлен. Ровно эта ошибка полгода жила на вебе.
 */
@Composable
fun rememberPlexMaterialTypography(): Typography {
    val sans = rememberPlexSans()
    return remember(sans) { withPlex(Typography(), sans) }
}

private fun withPlex(base: Typography, sans: FontFamily): Typography = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = sans),
    displayMedium = base.displayMedium.copy(fontFamily = sans),
    displaySmall = base.displaySmall.copy(fontFamily = sans),
    headlineLarge = base.headlineLarge.copy(fontFamily = sans),
    headlineMedium = base.headlineMedium.copy(fontFamily = sans),
    headlineSmall = base.headlineSmall.copy(fontFamily = sans),
    titleLarge = base.titleLarge.copy(fontFamily = sans),
    titleMedium = base.titleMedium.copy(fontFamily = sans),
    titleSmall = base.titleSmall.copy(fontFamily = sans),
    bodyLarge = base.bodyLarge.copy(fontFamily = sans),
    bodyMedium = base.bodyMedium.copy(fontFamily = sans),
    bodySmall = base.bodySmall.copy(fontFamily = sans),
    labelLarge = base.labelLarge.copy(fontFamily = sans),
    labelMedium = base.labelMedium.copy(fontFamily = sans),
    labelSmall = base.labelSmall.copy(fontFamily = sans),
)
