package com.example.animetracker.navigation

object Routes {
    const val HOME = "home"
    const val MY_LIST = "mylist"
    const val DETAILS = "details/{aniListId}"
    const val HISTORY = "history"

    fun buildDetailsRoute(aniListId: Int): String {
        return "details/$aniListId"
    }
}
