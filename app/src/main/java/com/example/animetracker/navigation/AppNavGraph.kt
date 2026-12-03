package com.example.animetracker.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import com.example.animetracker.ui.screens.AnimeDetailsScreen
import com.example.animetracker.ui.screens.CleanScreen
import com.example.animetracker.ui.screens.HistoryScreen
import com.example.animetracker.ui.screens.HomeScreen
import com.example.animetracker.ui.screens.MyListScreen
import com.example.animetracker.ui.screens.SettingsScreen
import com.example.animetracker.viewmodel.AnimeViewModel

@Composable
fun AppNavGraph(
    navController: NavHostController,
    viewModel: AnimeViewModel,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier
    ) {
        composable(Routes.HOME) {
            HomeScreen(
                viewModel = viewModel,
                onAnimeClick = { aniListId ->
                    navController.navigate(Routes.buildDetailsRoute(aniListId))
                }
            )
        }

        composable(Routes.MY_LIST) {
            MyListScreen(
                viewModel = viewModel,
                onSeasonClick = { anime ->
                    navController.navigate(Routes.buildDetailsRoute(anime.aniListId))
                },
                onAddWatchedShows = { navController.navigate(Routes.HISTORY) }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(viewModel = viewModel, onClean = { navController.navigate(Routes.CLEAN) })
        }

        composable(Routes.CLEAN) {
            CleanScreen(viewModel = viewModel, onBack = { navController.popBackStack() })
        }

        composable(Routes.HISTORY) {
            HistoryScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onAnimeClick = { aniListId ->
                    navController.navigate(Routes.buildDetailsRoute(aniListId))
                }
            )
        }

        composable(
            route = Routes.DETAILS,
            arguments = listOf(
                navArgument("aniListId") {
                    type = NavType.IntType
                }
            ),
            deepLinks = listOf(navDeepLink { uriPattern = Routes.DETAILS_DEEP_LINK })
        ) { backStackEntry ->
            val aniListId = backStackEntry.arguments?.getInt("aniListId") ?: 0
            AnimeDetailsScreen(
                aniListId = aniListId,
                viewModel = viewModel,
                onBack = {
                    navController.popBackStack()
                },
                onNavigateToDetails = { newId ->
                    // Navigate to details by replacing current backstack detail if navigating within sister seasons,
                    // or standard navigate to stack cleanly. Doing standard navigate is perfect.
                    navController.navigate(Routes.buildDetailsRoute(newId)) {
                        launchSingleTop = true
                    }
                }
            )
        }
    }
}
