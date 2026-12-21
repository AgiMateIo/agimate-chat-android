package ru.agimate.mobile.core.ui

import androidx.compose.runtime.Composable
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/**
 * Системный «назад» в общем UI: Android и desktop обрабатывают его одинаково.
 *
 * У каждого вызова — собственное состояние навигационного события: общий объект на два
 * обработчика `NavigationBackHandler` не пустит. Пока [enabled] ложно, событие не перехватывается
 * и уходит обработчику ниже по композиции: так ящик чата или открытая вью не съедают back, когда
 * закрывать нечего.
 */
@Composable
fun AgiBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val state = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state = state, isBackEnabled = enabled, onBackCompleted = onBack)
}
