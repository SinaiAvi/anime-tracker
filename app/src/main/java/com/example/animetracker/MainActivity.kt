package com.example.animetracker

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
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
    // Debug trigger comment
    private val viewModel: AnimeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Setup high-contrast full-bleed display elements
        enableEdgeToEdge()

        // Opened by the AniList sign-in redirect (cold start)
        if (savedInstanceState == null) viewModel.handleAuthRedirect(intent?.data)

        setContent {
            MyApplicationTheme {
                // Force Left-to-Right orientation even if Android system locale is right-to-left
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    val navController = rememberNavController()
                    val context = LocalContext.current
                    val userMessage by viewModel.userMessage.collectAsState()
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
                            val showBottomBar = currentRoute in listOf(Routes.HOME, Routes.MY_LIST)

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
        viewModel.handleAuthRedirect(intent.data)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }
}
