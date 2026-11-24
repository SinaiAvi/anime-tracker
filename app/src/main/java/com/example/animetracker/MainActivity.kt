package com.example.animetracker

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.animetracker.navigation.AppNavGraph
import com.example.animetracker.navigation.Routes
import com.example.animetracker.viewmodel.AnimeViewModel
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AnimeViewModel by viewModels()

    /** Intents that arrive while running (notification -> show page) for the nav controller. */
    private val newIntents = MutableStateFlow<Intent?>(null)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Setup high-contrast full-bleed display elements
        enableEdgeToEdge()

        // Opened by the AniList sign-in redirect (cold start)
        if (savedInstanceState == null) {
            viewModel.handleAuthRedirect(intent?.data)
            viewModel.handlePcLinkUri(intent?.data)   // the PC's QR code, opened with the phone camera
        }

        // "Downloaded on your PC" / "New episode" notifications need permission (Android 13+); asked once
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            lifecycleScope.launch {
                if (viewModel.shouldAskNotificationPermission()) {
                    viewModel.notificationPermissionAsked()
                    askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }

        setContent {
            MyApplicationTheme {
                // Force Left-to-Right orientation even if Android system locale is right-to-left
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    val navController = rememberNavController()
                    val context = LocalContext.current
                    val userMessage by viewModel.userMessage.collectAsState()
                    val pendingIntent by newIntents.collectAsState()
                    LaunchedEffect(pendingIntent) {
                        pendingIntent?.let {
                            navController.handleDeepLink(it)
                            newIntents.value = null
                        }
                    }
                    LaunchedEffect(userMessage) {
                        userMessage?.let {
                            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
                            viewModel.consumeUserMessage()
                        }
                    }

                    Scaffold(
                        bottomBar = {
                            val navBackStackEntry by navController.currentBackStackEntryAsState()
                            val currentRoute = navBackStackEntry?.destination?.route

                            // Display bottom selector navigation row only on root pages
                            val showBottomBar = currentRoute in listOf(Routes.HOME, Routes.MY_LIST, Routes.SETTINGS)

                            if (showBottomBar) {
                                NavigationBar(
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    tonalElevation = 0.dp,
                                    modifier = Modifier
                                        .windowInsetsPadding(WindowInsets.navigationBars)
                                        .testTag("app_navigation_bar")
                                ) {
                                    NavigationBarItem(
                                        selected = currentRoute == Routes.HOME,
                                        onClick = {
                                            navController.navigate(Routes.HOME) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = Icons.Default.Search,
                                                contentDescription = "Discover"
                                            )
                                        },
                                        label = { Text("Discover") },
                                        modifier = Modifier.testTag("nav_item_discover")
                                    )

                                    NavigationBarItem(
                                        selected = currentRoute == Routes.MY_LIST,
                                        onClick = {
                                            navController.navigate(Routes.MY_LIST) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = Icons.Default.List,
                                                contentDescription = "My List"
                                            )
                                        },
                                        label = { Text("My List") },
                                        modifier = Modifier.testTag("nav_item_mylist")
                                    )

                                    NavigationBarItem(
                                        selected = currentRoute == Routes.SETTINGS,
                                        onClick = {
                                            navController.navigate(Routes.SETTINGS) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = Icons.Default.Settings,
                                                contentDescription = "Settings"
                                            )
                                        },
                                        label = { Text("Settings") },
                                        modifier = Modifier.testTag("nav_item_settings")
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    ) { innerPadding ->
                        AppNavGraph(
                            navController = navController,
                            viewModel = viewModel,
                            modifier = Modifier.padding(innerPadding)
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Returning from the AniList sign-in page while the app is running
        if (viewModel.handleAuthRedirect(intent.data)) return
        if (viewModel.handlePcLinkUri(intent.data)) return
        setIntent(intent)
        newIntents.value = intent   // animetracker://anime/<id> from a notification
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }

    override fun onPause() {
        viewModel.onAppPaused()
        super.onPause()
    }
}
