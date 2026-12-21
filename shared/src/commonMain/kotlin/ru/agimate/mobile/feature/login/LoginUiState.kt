package ru.agimate.mobile.feature.login

import ru.agimate.mobile.core.ui.text.UiText

enum class LoginPhase { Idle, WaitingForBrowser, Exchanging }

data class LoginUiState(
    val phase: LoginPhase = LoginPhase.Idle,
    val message: UiText? = null,
)
