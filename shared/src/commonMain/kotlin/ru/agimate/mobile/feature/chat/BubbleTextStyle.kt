package ru.agimate.mobile.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import ru.agimate.mobile.core.ui.theme.AgiTheme

/** Текст пузыря: 14 sp / 20 sp — общий для своих, ответов агента, ошибок и markdown. */
@Composable
internal fun bubbleTextStyle(): TextStyle =
    AgiTheme.typography.body.copy(fontSize = 14.sp, lineHeight = 20.sp)
