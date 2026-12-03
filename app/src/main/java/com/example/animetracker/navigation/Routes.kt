package com.example.animetracker.navigation

object Routes {
    const val HOME = "home"
    const val MY_LIST = "mylist"
    const val DETAILS = "details/{aniListId}"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val CLEAN = "clean"
    /** Notifications open a show: animetracker://anime/<id> */
    const val DETAILS_DEEP_LINK = "animetracker://anime/{aniListId}"

    fun buildDetailsRoute(aniListId: Int): String {
        return "details/$aniListId"
    }
}
