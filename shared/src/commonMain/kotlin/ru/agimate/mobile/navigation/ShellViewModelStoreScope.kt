package ru.agimate.mobile.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner

/**
 * Свой `ViewModelStore` на весь шелл, когда смена раскладки возможна ([enabled]): при переходе
 * порога шелл уходит из композиции, и модели его `NavHost` и левой колонки должны освободиться,
 * а не копиться в корневом владельце.
 *
 * Где раскладка не меняется (Android/iOS, `twoPane = false`), остаётся платформенный владелец:
 * конфигурационные изменения — поворот экрана — не должны терять ViewModel.
 */
@Composable
internal fun ShellViewModelStoreScope(enabled: Boolean, content: @Composable () -> Unit) {
    if (!enabled) {
        content()
        return
    }
    val owner = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) {
        onDispose { owner.viewModelStore.clear() }
    }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}
