package ru.agimate.mobile.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.savedstate.read
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.push.PushChatTarget
import ru.agimate.mobile.core.ui.components.EmptyState
import ru.agimate.mobile.core.ui.theme.AgiTheme
import ru.agimate.mobile.feature.contacts.ContactsScreen
import ru.agimate.mobile.feature.contacts.ContactsViewModel
import ru.agimate.mobile.shared.generated.resources.Res
import ru.agimate.mobile.shared.generated.resources.wide_select_agent_description
import ru.agimate.mobile.shared.generated.resources.wide_select_agent_title

private val AGENTS_PANE_WIDTH = 300.dp

/** Владелец ViewModel левой колонки: умирает вместе с шеллом (sign-out, смена сессии). */
private class ShellViewModelStoreOwner : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

/**
 * Широкая раскладка: постоянный список агентов слева и правый `NavHost` с теми же маршрутами
 * продукта. У левой колонки свой `ViewModelStore`: при выходе из аккаунта шелл уходит из
 * композиции, стор чистится, и агенты прошлого аккаунта не остаются на экране.
 */
@Composable
internal fun WideShell(
    onSignOut: () -> Unit,
    pendingChat: PushChatTarget?,
    onPendingChatHandled: () -> Unit,
    canNavigateAway: Boolean,
    onCanNavigateAwayChange: (Boolean) -> Unit,
) {
    val rightNavController = rememberNavController()
    val capabilities = LocalPlatformCapabilities.current

    LaunchedEffect(pendingChat) {
        val target = pendingChat ?: return@LaunchedEffect
        rightNavController.navigate(
            Routes.chat(
                agentId = target.agentId,
                sessionId = target.sessionId,
                agentName = target.agentName,
            )
        ) {
            popUpTo(Routes.CHAT) { inclusive = true }
        }
        onPendingChatHandled()
    }

    val entry by rightNavController.currentBackStackEntryAsState()
    val currentRoute = entry?.destination?.route
    val activeAgentId = activeAgentIdOf(
        currentRoute,
        entry?.arguments?.read { getStringOrNull("agentId") },
    )

    // Создание агента не публикует строку контакта, а левая колонка остаётся в композиции:
    // после перехода из мастера в чат перечитываем список, чтобы новый агент в нём появился.
    var contactsRefreshKey by remember { mutableIntStateOf(0) }
    var previousRoute by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(currentRoute) {
        if (previousRoute == Routes.CREATE_AGENT && currentRoute == Routes.CHAT) {
            contactsRefreshKey++
        }
        previousRoute = currentRoute
    }

    Row(modifier = Modifier.fillMaxSize()) {
        val shellOwner = remember { ShellViewModelStoreOwner() }
        DisposableEffect(shellOwner) {
            onDispose { shellOwner.viewModelStore.clear() }
        }
        CompositionLocalProvider(LocalViewModelStoreOwner provides shellOwner) {
            ContactsPane(
                activeAgentId = activeAgentId,
                refreshKey = contactsRefreshKey,
                onNavigate = { target ->
                    leftPaneNavigation(currentRoute, activeAgentId, canNavigateAway, target)?.let { route ->
                        rightNavController.navigate(route) {
                            popUpTo(Routes.WIDE_EMPTY) { inclusive = false }
                        }
                    }
                },
            )
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(AgiTheme.colors.hairline)
        )
        NavHost(
            navController = rightNavController,
            startDestination = Routes.WIDE_EMPTY,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            composable(Routes.WIDE_EMPTY) { WideEmptyPane() }
            productDestinations(
                navController = rightNavController,
                capabilities = capabilities,
                wide = true,
                sharedBounds = null,
                onSignOut = onSignOut,
                onCanNavigateAwayChange = onCanNavigateAwayChange,
            )
        }
    }
}

@Composable
private fun ContactsPane(
    activeAgentId: String?,
    refreshKey: Int,
    onNavigate: (LeftPaneTarget) -> Unit,
) {
    val viewModel: ContactsViewModel = metroViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Первая композиция и так грузит список через `init`; эффект нужен только для повторных
    // срабатываний после создания агента.
    LaunchedEffect(refreshKey) {
        if (refreshKey > 0) viewModel.load(refresh = true)
    }
    ContactsScreen(
        state = state,
        onQueryChange = viewModel::onQueryChange,
        onContactClick = { contact ->
            onNavigate(LeftPaneTarget.Agent(contact.agentId, contact.name, contact.enabled))
        },
        onCreateAgent = { onNavigate(LeftPaneTarget.CreateAgent) },
        onProfile = { onNavigate(LeftPaneTarget.Profile) },
        onRetry = viewModel::load,
        onResume = { viewModel.load(refresh = true) },
        activeAgentId = activeAgentId,
        modifier = Modifier.width(AGENTS_PANE_WIDTH).fillMaxHeight(),
    )
}

@Composable
private fun WideEmptyPane() {
    EmptyState(
        title = stringResource(Res.string.wide_select_agent_title),
        description = stringResource(Res.string.wide_select_agent_description),
    )
}
