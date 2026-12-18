package com.captionstudio.app

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.captionstudio.app.navigation.AppDestination
import com.captionstudio.feature.home.HomeScreen
import com.captionstudio.feature.live.LiveCaptionsScreen
import com.captionstudio.feature.models.LanguagePacksScreen
import com.captionstudio.feature.video.VideoCaptionsScreen

@Composable
fun CaptionStudioApp(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    NavHost(
        navController = navController,
        startDestination = AppDestination.Home.route,
        modifier = modifier.fillMaxSize(),
        enterTransition = {
            fadeIn(animationSpec = tween(240)) +
                slideInHorizontally(
                    animationSpec = tween(320),
                    initialOffsetX = { fullWidth -> fullWidth / 6 },
                )
        },
        exitTransition = {
            fadeOut(animationSpec = tween(180))
        },
        popEnterTransition = {
            fadeIn(animationSpec = tween(220))
        },
        popExitTransition = {
            fadeOut(animationSpec = tween(200)) +
                slideOutHorizontally(
                    animationSpec = tween(280),
                    targetOffsetX = { fullWidth -> fullWidth / 6 },
                )
        },
    ) {
        composable(route = AppDestination.Home.route) {
            HomeScreen(
                onOpenVideoCaptions = {
                    navController.navigate(AppDestination.VideoCaptions.route)
                },
                onOpenLiveCaptions = {
                    navController.navigate(AppDestination.LiveCaptions.route)
                },
                onOpenLanguagePacks = {
                    navController.navigate(AppDestination.LanguagePacks.route)
                },
            )
        }
        composable(route = AppDestination.VideoCaptions.route) {
            VideoCaptionsScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(route = AppDestination.LiveCaptions.route) {
            LiveCaptionsScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
        composable(route = AppDestination.LanguagePacks.route) {
            LanguagePacksScreen(
                onNavigateBack = { navController.popBackStack() },
            )
        }
    }
}
