package ru.agimate.mobile.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope.ResizeMode.Companion.scaleToBounds
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.DefaultNavTransitions
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.zacsweers.metrox.viewmodel.metroViewModel
import ru.agimate.mobile.core.platform.LocalPlatformCapabilities
import ru.agimate.mobile.core.platform.rememberNotificationPermission
import ru.agimate.mobile.core.push.PushChatTarget
import ru.agimate.mobile.core.ui.isTwoPaneLayout
import ru.agimate.mobile.core.ui.resolveWideLayout
import ru.agimate.mobile.core.ui.theme.AgiMotion
import ru.agimate.mobile.feature.contacts.ContactsScreen
import ru.agimate.mobile.feature.contacts.ContactsViewModel

/** Маршруты внутри продукта. Собраны в одном месте, чтобы строки не разъезжались по экранам. */
object Routes {
    const val CONTACTS = "contacts"
    /** Пустая правая колонка широкой раскладки: агент ещё не выбран. */
    const val WIDE_EMPTY = "wide-empty"
    const val CREATE_AGENT = "create-agent"
    const val PROFILE = "profile"
    const val SETTINGS = "settings"
    const val AUTH_METHODS = "auth-methods"
    const val FILES = "files"

    const val CHAT =
        "chat?agentId={agentId}&sessionId={sessionId}&new={new}&agentName={agentName}&agentEnabled={agentEnabled}"

    /**
     * Адрес чата. Все параметры необязательны: черновик агента — это `agentId` без `sessionId`,
     * явный «Новый чат» — `new = true`, а неизвестное имя или выключенность агента опускаются,
     * чтобы адрес оставался коротким и стабильным.
     */
    fun chat(
        agentId: String?,
        sessionId: String? = null,
        new: Boolean = false,
        agentName: String = "",
        agentEnabled: Boolean = true,
    ): String {
        val params = buildList {
            agentId?.takeIf { it.isNotBlank() }?.let { add("agentId=${encodeRouteArg(it)}") }
            sessionId?.takeIf { it.isNotBlank() }?.let { add("sessionId=${encodeRouteArg(it)}") }
            if (new) add("new=1")
            if (agentName.isNotBlank()) add("agentName=${encodeRouteArg(agentName)}")
            if (!agentEnabled) add("agentEnabled=0")
        }
        return if (params.isEmpty()) "chat" else "chat?" + params.joinToString("&")
    }

    /** Вью агента. `agentId` обязателен — без него список не у кого спросить. */
    const val AGENT_VIEWS = "agent-views/{agentId}?agentName={agentName}"

    fun agentViews(agentId: String, agentName: String) =
        "agent-views/${encodeRouteArg(agentId)}?agentName=${encodeRouteArg(agentName)}"

    /** Одна вью на весь экран. Сегменты кодируются: id приходят с сервера, а не из констант. */
    const val AGENT_VIEW = "agent-view/{agentId}/{sessionId}/{toolCallId}"

    fun agentView(agentId: String, sessionId: String, toolCallId: String) =
        "agent-view/${encodeRouteArg(agentId)}/${encodeRouteArg(sessionId)}/${encodeRouteArg(toolCallId)}"
}

/**
 * Процентное кодирование аргумента маршрута по UTF-8 байтам: неразрешёнными остаются только
 * `A-Z a-z 0-9 - _ . ~`, остальное — `%XX` заглавными.
 *
 * Своё, а не платформенное `Uri.encode`: общий код живёт на обеих платформах, а кириллица, пробел
 * и `/` в идентификаторах не должны дробить сегмент маршрута или добавлять query.
 */
internal fun encodeRouteArg(value: String): String {
    val bytes = value.encodeToByteArray()
    val out = StringBuilder(bytes.size)
    for (byte in bytes) {
        val code = byte.toInt() and 0xFF
        if (code in 0x41..0x5A || code in 0x61..0x7A || code in 0x30..0x39 ||
            code == 0x2D || code == 0x5F || code == 0x2E || code == 0x7E
        ) {
            out.append(code.toChar())
        } else {
            out.append('%')
            out.append(HEX[code shr 4])
            out.append(HEX[code and 0x0F])
        }
    }
    return out.toString()
}

private const val HEX = "0123456789ABCDEF"

@Composable
fun MainGraph(
    onSignOut: () -> Unit,
    pendingChat: PushChatTarget? = null,
    onPendingChatHandled: () -> Unit = {},
) {
    // Разрешение спрашивается один раз на оба шелла: смена раскладки не должна повторять запрос.
    rememberNotificationPermission()

    // Раскладка переключается только когда чат не в отправке: уничтожение `ChatViewModel`
    // отменило бы запрос, а черновик к этому моменту уже очищен.
    var activeChatCanLeave by remember { mutableStateOf(true) }
    val twoPane = isTwoPaneLayout()
    var wide by remember { mutableStateOf(twoPane) }
    LaunchedEffect(twoPane, activeChatCanLeave) {
        wide = resolveWideLayout(current = wide, target = twoPane, canNavigateAway = activeChatCanLeave)
    }

    if (wide) {
        WideShell(
            onSignOut = onSignOut,
            pendingChat = pendingChat,
            onPendingChatHandled = onPendingChatHandled,
            canNavigateAway = activeChatCanLeave,
            onCanNavigateAwayChange = { activeChatCanLeave = it },
        )
    } else {
        NarrowShell(
            onSignOut = onSignOut,
            pendingChat = pendingChat,
            onPendingChatHandled = onPendingChatHandled,
            onCanNavigateAwayChange = { activeChatCanLeave = it },
        )
    }
}

@Composable
private fun NarrowShell(
    onSignOut: () -> Unit,
    pendingChat: PushChatTarget?,
    onPendingChatHandled: () -> Unit,
    onCanNavigateAwayChange: (Boolean) -> Unit,
) {
    val capabilities = LocalPlatformCapabilities.current
    // На Android/iOS смена раскладки невозможна (`twoPane = false`), и подмена владельца
    // очищала бы модели при повороте экрана. На desktop переход узко↔широко пересоздаёт шелл,
    // и модели NavHost прошлой раскладки не должны копиться в корневом владельце.
    ShellViewModelStoreScope(enabled = capabilities.twoPane) {
        NarrowShellContent(
            onSignOut = onSignOut,
            pendingChat = pendingChat,
            onPendingChatHandled = onPendingChatHandled,
            onCanNavigateAwayChange = onCanNavigateAwayChange,
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun NarrowShellContent(
    onSignOut: () -> Unit,
    pendingChat: PushChatTarget?,
    onPendingChatHandled: () -> Unit,
    onCanNavigateAwayChange: (Boolean) -> Unit,
) {
    val navController = rememberNavController()
    val capabilities = LocalPlatformCapabilities.current

    // Тап по уведомлению открывает переписку. `popUpTo` вместо `launchSingleTop`: последний
    // переиспользует запись маршрута вместе с её `ViewModelStore`, и пуш другой переписки при
    // открытом чате оставил бы старый `ChatViewModel` со старым id, не запустив `init`.
    LaunchedEffect(pendingChat) {
        val target = pendingChat ?: return@LaunchedEffect
        navController.navigate(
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

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        val sharedScope = this
        val boundsTransform = BoundsTransform { _, _ ->
            tween(AgiMotion.nav, easing = AgiMotion.standard)
        }
        val navFade = tween<Float>(AgiMotion.nav, easing = AgiMotion.standard)
        val bounds = remember(sharedScope) {
            SharedChatBounds(
                sharedScope = sharedScope,
                enter = fadeIn(navFade),
                exit = fadeOut(navFade),
                boundsTransform = boundsTransform,
            )
        }

        NavHost(
            navController = navController,
            startDestination = Routes.CONTACTS,
            modifier = Modifier.fillMaxSize(),
            enterTransition = {
                if (isContactsToChat()) fadeIn(navFade)
                else DefaultNavTransitions.enterTransition.invoke(this)
            },
            exitTransition = {
                if (isContactsToChat()) fadeOut(navFade)
                else DefaultNavTransitions.exitTransition.invoke(this)
            },
            popEnterTransition = {
                if (isChatToContacts()) fadeIn(navFade)
                else DefaultNavTransitions.enterTransition.invoke(this)
            },
            popExitTransition = {
                if (isChatToContacts()) fadeOut(navFade)
                else DefaultNavTransitions.exitTransition.invoke(this)
            },
            predictivePopEnterTransition = { swipeEdge ->
                if (isChatToContacts()) fadeIn(navFade)
                else DefaultNavTransitions.predictivePopEnterTransition.invoke(this, swipeEdge)
            },
            predictivePopExitTransition = { swipeEdge ->
                if (isChatToContacts()) fadeOut(navFade)
                else DefaultNavTransitions.predictivePopExitTransition.invoke(this, swipeEdge)
            },
        ) {
            // `enterTransition = null` выбирает перегрузку `composable` с приёмником
            // `AnimatedContentScope`, а он же — `AnimatedVisibilityScope` для shared-bounds.
            // Значение `null` само по себе означает «наследовать переходы NavHost».
            composable(
                route = Routes.CONTACTS,
                enterTransition = null,
            ) { _ ->
                val visibilityScope = this
                val viewModel: ContactsViewModel = metroViewModel()
                val state by viewModel.state.collectAsStateWithLifecycle()

                ContactsScreen(
                    state = state,
                    onQueryChange = viewModel::onQueryChange,
                    onContactClick = { contact ->
                        // Тап по контакту — это «написать». Сессию заводит сам чат при первом
                        // сообщении, а стартовую выбирает правило входа по первой странице списка.
                        navController.navigate(
                            Routes.chat(
                                agentId = contact.agentId,
                                agentName = contact.name,
                                agentEnabled = contact.enabled,
                            )
                        )
                    },
                    onCreateAgent = { navController.navigate(Routes.CREATE_AGENT) },
                    onProfile = { navController.navigate(Routes.PROFILE) },
                    onRetry = { viewModel.load() },
                    onResume = { viewModel.load(refresh = true) },
                    rowModifier = { agentId ->
                        bounds.windowModifier(
                            agentId = agentId,
                            visibilityScope = visibilityScope,
                            resizeMode = scaleToBounds(
                                ContentScale.FillWidth,
                                Alignment.TopStart,
                            ),
                        )
                    },
                    headModifier = { agentId ->
                        bounds.headModifier(
                            agentId = agentId,
                            visibilityScope = visibilityScope,
                        )
                    },
                )
            }

            productDestinations(
                navController = navController,
                capabilities = capabilities,
                wide = false,
                sharedBounds = bounds,
                onSignOut = onSignOut,
                onCanNavigateAwayChange = onCanNavigateAwayChange,
            )
        }
    }
}

/** Возврат из чата в контакты: для него общие элементы перетекают обратно в список. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isChatToContacts(): Boolean =
    initialState.destination.route == Routes.CHAT &&
        targetState.destination.route == Routes.CONTACTS

/** Переход из списка агентов в чат: окно чата раскрывается из строки агента. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isContactsToChat(): Boolean =
    initialState.destination.route == Routes.CONTACTS &&
        targetState.destination.route == Routes.CHAT
