package com.captionstudio.app.navigation

/**
 * Top-level navigation destinations. Feature modules expose composables and
 * callbacks; only the app module knows about navigation routes.
 */
sealed class AppDestination(val route: String) {
    data object Home : AppDestination("home")
    data object VideoCaptions : AppDestination("video_captions")
    data object LiveCaptions : AppDestination("live_captions")
    data object LanguagePacks : AppDestination("language_packs")
}
