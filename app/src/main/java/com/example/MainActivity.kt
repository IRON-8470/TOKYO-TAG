package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.domain.model.AppPlayMode
import com.example.domain.model.AppSettingsState
import com.example.ui.navigation.ActiveGameRoute
import com.example.ui.navigation.CreateGameRoute
import com.example.ui.navigation.GameDetailRoute
import com.example.ui.navigation.GameResultRoute
import com.example.ui.navigation.HistoryRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.JoinGameRoute
import com.example.ui.navigation.LobbyRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.screens.create.CreateGameScreen
import com.example.ui.screens.create.CreateGameViewModel
import com.example.ui.screens.game.ActiveGameScreen
import com.example.ui.screens.game.ActiveGameViewModel
import com.example.ui.screens.history.GameDetailScreen
import com.example.ui.screens.history.GameHistoryScreen
import com.example.ui.screens.history.HistoryViewModel
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.join.JoinGameScreen
import com.example.ui.screens.join.JoinGameViewModel
import com.example.ui.screens.lobby.LobbyScreen
import com.example.ui.screens.lobby.LobbyViewModel
import com.example.ui.screens.result.GameResultScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.settings.SettingsViewModel
import com.example.ui.theme.TokyoTagTheme
import com.example.ui.theme.resolveIsDarkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val container = (application as TokyoTagApp).container
        setContent {
            val settings by container.preferencesDataStore.settingsFlow
                .collectAsStateWithLifecycle(initialValue = AppSettingsState())
            val isDark = resolveIsDarkTheme(settings.themeMode)
            val view = LocalView.current

            if (!view.isInEditMode) {
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !isDark
                    controller.isAppearanceLightNavigationBars = !isDark
                }
            }

            TokyoTagTheme(themeMode = settings.themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    TokyoTagRootApp(container = container)
                }
            }
        }
    }
}

@Composable
fun TokyoTagRootApp(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val focusManager = LocalFocusManager.current
    val textToolbar = LocalTextToolbar.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val settings by container.preferencesDataStore.settingsFlow
        .collectAsStateWithLifecycle(initialValue = AppSettingsState())
    val authState by container.authGateway.authState.collectAsStateWithLifecycle()

    val scopeKey = "${settings.playMode.name}_${authState.uid ?: "guest"}"

    val showBottomBar = currentDestination?.let { dest ->
        dest.hasRoute<HomeRoute>() ||
            dest.hasRoute<HistoryRoute>() ||
            dest.hasRoute<SettingsRoute>()
    } ?: true

    val navigateToTopTab: (Any) -> Unit = { target ->
        if (textToolbar.status == TextToolbarStatus.Shown) {
            textToolbar.hide()
        }
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        navController.navigate(target) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    val isHome = currentDestination?.hasRoute<HomeRoute>() == true
                    val isHistory = currentDestination?.hasRoute<HistoryRoute>() == true
                    val isSettings = currentDestination?.hasRoute<SettingsRoute>() == true

                    NavigationBarItem(
                        selected = isHome,
                        onClick = { navigateToTopTab(HomeRoute) },
                        icon = {
                            Icon(
                                if (isHome) Icons.Filled.Home else Icons.Outlined.Home,
                                contentDescription = "ホーム",
                            )
                        },
                        label = { Text("ホーム") },
                        modifier = Modifier.testTag("bottom_nav_home"),
                    )
                    NavigationBarItem(
                        selected = isHistory,
                        onClick = { navigateToTopTab(HistoryRoute) },
                        icon = {
                            Icon(
                                if (isHistory) Icons.Filled.History else Icons.Outlined.History,
                                contentDescription = "ゲーム履歴",
                            )
                        },
                        label = { Text("ゲーム履歴") },
                        modifier = Modifier.testTag("bottom_nav_history"),
                    )
                    NavigationBarItem(
                        selected = isSettings,
                        onClick = { navigateToTopTab(SettingsRoute) },
                        icon = {
                            Icon(
                                if (isSettings) Icons.Filled.Settings else Icons.Outlined.Settings,
                                contentDescription = "設定",
                            )
                        },
                        label = { Text("設定") },
                        modifier = Modifier.testTag("bottom_nav_settings"),
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = HomeRoute,
            ) {
                composable<HomeRoute> {
                    val vm: HomeViewModel = viewModel(
                        factory = HomeViewModel.factory(
                            container.gameRepository,
                            container.locationRepository,
                            container.preferencesDataStore,
                            container.authGateway,
                        )
                    )
                    HomeScreen(
                        viewModel = vm,
                        onCreateGame = { navController.navigate(CreateGameRoute) },
                        onJoinGame = { navController.navigate(JoinGameRoute) },
                        onResumeActiveGame = { id -> navController.navigate(ActiveGameRoute(id)) },
                        onOpenLobby = { id -> navController.navigate(LobbyRoute(id)) },
                        onOpenHistory = { navigateToTopTab(HistoryRoute) },
                        onOpenGameDetail = { id -> navController.navigate(GameDetailRoute(id)) },
                        modifier = Modifier.padding(innerPadding),
                    )
                }

                composable<HistoryRoute> {
                    val vm: HistoryViewModel = viewModel(
                        factory = HistoryViewModel.factory(
                            container.gameRepository,
                            container.preferencesDataStore,
                        )
                    )
                    GameHistoryScreen(
                        viewModel = vm,
                        onOpenGameDetail = { id -> navController.navigate(GameDetailRoute(id)) },
                        modifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding()),
                    )
                }

                composable<SettingsRoute> {
                    val vm: SettingsViewModel = viewModel(
                        factory = SettingsViewModel.factory(
                            container.preferencesDataStore,
                            container.locationRepository,
                            container.gameRepository,
                            container.authGateway,
                            container.firestoreGameRepository,
                        )
                    )
                    SettingsScreen(
                        viewModel = vm,
                        modifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding()),
                    )
                }

                composable<CreateGameRoute> {
                    val vm: CreateGameViewModel = viewModel(
                        factory = CreateGameViewModel.factory(
                            container.gameRepository,
                            container.preferencesDataStore,
                            container.authGateway,
                        )
                    )
                    CreateGameScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() },
                        onGameCreated = { gameId ->
                            navController.navigate(LobbyRoute(gameId)) {
                                popUpTo(CreateGameRoute) { inclusive = true }
                            }
                        },
                    )
                }

                composable<JoinGameRoute> {
                    val vm: JoinGameViewModel = viewModel(
                        factory = JoinGameViewModel.factory(
                            container.gameRepository,
                            container.preferencesDataStore,
                            container.authGateway,
                        )
                    )
                    JoinGameScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() },
                        onJoinedLobby = { gameId ->
                            navController.navigate(LobbyRoute(gameId)) {
                                popUpTo(JoinGameRoute) { inclusive = true }
                            }
                        },
                    )
                }

                composable<LobbyRoute> { entry ->
                    val route = entry.toRoute<LobbyRoute>()
                    val vm: LobbyViewModel = viewModel(
                        key = "lobby_${route.gameId}_$scopeKey",
                        factory = LobbyViewModel.factory(route.gameId, container.gameRepository),
                    )
                    LobbyScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() },
                        onLobbyClosed = {
                            navController.navigate(HomeRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    inclusive = false
                                }
                                launchSingleTop = true
                            }
                        },
                        onGameStarted = { activeId ->
                            navController.navigate(ActiveGameRoute(activeId)) {
                                popUpTo(LobbyRoute(route.gameId)) { inclusive = true }
                            }
                        },
                    )
                }

                composable<ActiveGameRoute> { entry ->
                    val route = entry.toRoute<ActiveGameRoute>()
                    val vm: ActiveGameViewModel = viewModel(
                        key = "active_${route.gameId}_$scopeKey",
                        factory = ActiveGameViewModel.factory(
                            route.gameId,
                            container.gameRepository,
                            container.locationRepository,
                            container.preferencesDataStore,
                        ),
                    )
                    ActiveGameScreen(
                        viewModel = vm,
                        onExitToHome = {
                            navController.navigate(HomeRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    inclusive = false
                                }
                                launchSingleTop = true
                            }
                        },
                        onNavigateToResult = { endedId ->
                            navController.navigate(GameResultRoute(endedId)) {
                                popUpTo(ActiveGameRoute(route.gameId)) { inclusive = true }
                            }
                        },
                    )
                }

                composable<GameResultRoute> { entry ->
                    val route = entry.toRoute<GameResultRoute>()
                    GameResultScreen(
                        gameId = route.gameId,
                        gameRepository = container.gameRepository,
                        onOpenRoutePlayback = { id ->
                            navController.navigate(GameDetailRoute(id))
                        },
                        onReturnHome = {
                            navController.navigate(HomeRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    inclusive = false
                                }
                                launchSingleTop = true
                            }
                        },
                    )
                }

                composable<GameDetailRoute> { entry ->
                    val route = entry.toRoute<GameDetailRoute>()
                    val vm: HistoryViewModel = viewModel(
                        factory = HistoryViewModel.factory(
                            container.gameRepository,
                            container.preferencesDataStore,
                        )
                    )
                    GameDetailScreen(
                        gameId = route.gameId,
                        viewModel = vm,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}
