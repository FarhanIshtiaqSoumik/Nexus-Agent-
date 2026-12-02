package com.example.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.AppContainer
import com.example.ui.components.AppDrawerContent
import com.example.ui.screens.activity.ActivityApprovalsScreen
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.chat.ConversationDetailsScreen
import com.example.ui.screens.connectors.ConnectorsHubScreen
import com.example.ui.screens.files.LocalFilesScreen
import com.example.ui.screens.memory.MemoryScreen
import com.example.ui.screens.onboarding.OnboardingScreen
import com.example.ui.screens.providers.ProvidersScreen
import com.example.ui.screens.research.ResearchScreen
import com.example.ui.screens.settings.NoticesScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.tasks.TaskHistoryScreen
import com.example.ui.screens.tasks.TasksScreen
import com.example.ui.screens.usage.UsageScreen
import kotlinx.coroutines.launch

@Composable
fun CairnNavHost(
    container: AppContainer,
    windowSizeClass: WindowSizeClass,
    initialOnboardingCompleted: Boolean,
    oauthBannerMessage: String?,
    onDismissOAuthBanner: () -> Unit,
) {
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val chatViewModel: ChatViewModel = viewModel(
        factory = ChatViewModel.Factory(container = container, initialConversationId = null)
    )
    val activeConversations by chatViewModel.activeConversations.collectAsStateWithLifecycle()
    val archivedConversations by chatViewModel.archivedConversations.collectAsStateWithLifecycle()
    val activeConversationId by chatViewModel.activeConversationId.collectAsStateWithLifecycle()
    val searchQuery by chatViewModel.searchQuery.collectAsStateWithLifecycle()
    val liveTurn by chatViewModel.liveTurn.collectAsStateWithLifecycle()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestinationRoute = backStackEntry?.destination?.route.orEmpty()
    val isOnboarding = currentDestinationRoute.contains("Onboarding")
    val isExpandedWidth = windowSizeClass.widthSizeClass == WindowWidthSizeClass.Expanded && !isOnboarding

    val drawerContent: @Composable () -> Unit = {
        AppDrawerContent(
            conversations = activeConversations,
            archivedConversations = archivedConversations,
            activeConversationId = activeConversationId,
            searchQuery = searchQuery,
            hasPendingApproval = liveTurn.pendingApproval != null,
            runningTaskCount = if (liveTurn.isRunning) 1 else 0,
            onSearchQueryChange = { chatViewModel.updateSearchQuery(it) },
            onNewChat = { temporary ->
                chatViewModel.createNewConversation(temporary)
                scope.launch { drawerState.close() }
                if (!currentDestinationRoute.contains("Chat")) {
                    navController.navigate(CairnRoute.Chat()) {
                        popUpTo<CairnRoute.Chat> { inclusive = true }
                        launchSingleTop = true
                    }
                }
            },
            onSelectConversation = { id ->
                chatViewModel.selectConversation(id)
                scope.launch { drawerState.close() }
                if (!currentDestinationRoute.contains("Chat")) {
                    navController.navigate(CairnRoute.Chat(id)) {
                        popUpTo<CairnRoute.Chat> { inclusive = true }
                        launchSingleTop = true
                    }
                }
            },
            onNavigate = { route ->
                scope.launch { drawerState.close() }
                navController.navigate(route) {
                    launchSingleTop = true
                }
            }
        )
    }

    val startDest: CairnRoute = if (initialOnboardingCompleted) CairnRoute.Chat() else CairnRoute.Onboarding

    Box(modifier = Modifier.fillMaxSize()) {
        if (isExpandedWidth) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(modifier = Modifier.width(300.dp)) {
                        drawerContent()
                    }
                }
            ) {
                CairnRoutesGraph(
                    navController = navController,
                    startDestination = startDest,
                    container = container,
                    chatViewModel = chatViewModel,
                    showDrawerIcon = false,
                    onOpenDrawer = {},
                    oauthBannerMessage = oauthBannerMessage,
                    onDismissOAuthBanner = onDismissOAuthBanner,
                )
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = !isOnboarding,
                drawerContent = {
                    ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
                        drawerContent()
                    }
                }
            ) {
                CairnRoutesGraph(
                    navController = navController,
                    startDestination = startDest,
                    container = container,
                    chatViewModel = chatViewModel,
                    showDrawerIcon = true,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    oauthBannerMessage = oauthBannerMessage,
                    onDismissOAuthBanner = onDismissOAuthBanner,
                )
            }
        }
    }
}

@Composable
private fun CairnRoutesGraph(
    navController: NavHostController,
    startDestination: CairnRoute,
    container: AppContainer,
    chatViewModel: ChatViewModel,
    showDrawerIcon: Boolean,
    onOpenDrawer: () -> Unit,
    oauthBannerMessage: String?,
    onDismissOAuthBanner: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.fillMaxSize()
        ) {
            composable<CairnRoute.Onboarding> {
                OnboardingScreen(
                    container = container,
                    onFinish = {
                        navController.navigate(CairnRoute.Chat()) {
                            popUpTo<CairnRoute.Onboarding> { inclusive = true }
                        }
                    }
                )
            }

            composable<CairnRoute.Chat> { entry ->
                val route = entry.toRoute<CairnRoute.Chat>()
                LaunchedEffect(route.conversationId) {
                    if (!route.conversationId.isNullOrBlank()) {
                        chatViewModel.selectConversation(route.conversationId)
                    }
                }
                ChatScreen(
                    viewModel = chatViewModel,
                    showDrawerIcon = showDrawerIcon,
                    onOpenDrawer = onOpenDrawer,
                    onNavigate = { target -> navController.navigate(target) { launchSingleTop = true } }
                )
            }

            composable<CairnRoute.ConversationDetails> { entry ->
                val route = entry.toRoute<CairnRoute.ConversationDetails>()
                ConversationDetailsScreen(
                    container = container,
                    conversationId = route.conversationId,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<CairnRoute.Providers> {
                ProvidersScreen(
                    container = container,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<CairnRoute.Memory> {
                MemoryScreen(
                    container = container,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<CairnRoute.Connectors> {
                ConnectorsHubScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onNavigate = { target -> navController.navigate(target) { launchSingleTop = true } }
                )
            }

            composable<CairnRoute.LocalFiles> { entry ->
                val route = entry.toRoute<CairnRoute.LocalFiles>()
                LocalFilesScreen(
                    container = container,
                    initialUriString = route.uriString,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<CairnRoute.Research> {
                ResearchScreen(
                    container = container,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<CairnRoute.Tasks> {
                TasksScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onOpenTaskHistory = { taskId ->
                        navController.navigate(CairnRoute.TaskHistory(taskId))
                    }
                )
            }

            composable<CairnRoute.TaskHistory> { entry ->
                val route = entry.toRoute<CairnRoute.TaskHistory>()
                TaskHistoryScreen(
                    container = container,
                    taskId = route.taskId,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<CairnRoute.Usage> {
                UsageScreen(
                    container = container,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<CairnRoute.Activity> {
                ActivityApprovalsScreen(
                    container = container,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<CairnRoute.Settings> {
                SettingsScreen(
                    container = container,
                    onBack = { navController.popBackStack() },
                    onNavigate = { target -> navController.navigate(target) { launchSingleTop = true } }
                )
            }

            composable<CairnRoute.Notices> {
                NoticesScreen(onBack = { navController.popBackStack() })
            }
        }

        if (!oauthBannerMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(12.dp)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = oauthBannerMessage,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismissOAuthBanner) {
                        Text("Dismiss")
                    }
                }
            }
        }
    }
}
