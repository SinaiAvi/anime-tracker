package com.example.animetracker.data.sync

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class AniListAccount(
    val token: String,
    val userId: Int,
    val name: String,
    val avatarUrl: String?
)

private val Context.authDataStore by preferencesDataStore(name = "anilist_auth")

/** Keeps the AniList token and account in app-private storage (excluded from backups). */
class AuthStore(context: Context) {
    private val store = context.applicationContext.authDataStore

    val account: Flow<AniListAccount?> = store.data.map { it.toAccount() }

    val lastSyncAt: Flow<Long> = store.data.map { it[LAST_SYNC] ?: 0L }

    suspend fun currentAccount(): AniListAccount? = account.first()

    suspend fun save(account: AniListAccount) {
        store.edit {
            it[TOKEN] = account.token
            it[USER_ID] = account.userId
            it[NAME] = account.name
            it[LAST_USER_ID] = account.userId
            if (account.avatarUrl != null) it[AVATAR] = account.avatarUrl else it.remove(AVATAR)
        }
    }

    suspend fun setLastSync(time: Long) {
        store.edit { it[LAST_SYNC] = time }
    }

    /** The AniList user this phone's list was last synced with (kept after sign-out). */
    suspend fun lastUserId(): Int? = store.data.first()[LAST_USER_ID]

    /** Signs out: removes the token and account, keeps [lastUserId]. */
    suspend fun clear() {
        store.edit {
            it.remove(TOKEN); it.remove(USER_ID); it.remove(NAME); it.remove(AVATAR); it.remove(LAST_SYNC)
        }
    }

    private fun Preferences.toAccount(): AniListAccount? {
        val token = this[TOKEN] ?: return null
        val id = this[USER_ID] ?: return null
        return AniListAccount(token, id, this[NAME] ?: "", this[AVATAR])
    }

    companion object {
        private val TOKEN = stringPreferencesKey("token")
        private val USER_ID = intPreferencesKey("user_id")
        private val NAME = stringPreferencesKey("name")
        private val AVATAR = stringPreferencesKey("avatar")
        private val LAST_SYNC = longPreferencesKey("last_sync")
        private val LAST_USER_ID = intPreferencesKey("last_user_id")

        const val REDIRECT_SCHEME = "animetracker"
        const val REDIRECT_HOST = "anilist-auth"

        /** AniList implicit-grant sign-in page; it redirects to animetracker://anilist-auth#access_token=... */
        fun authorizeUrl(clientId: String): String =
            "https://anilist.co/api/v2/oauth/authorize?client_id=${Uri.encode(clientId)}&response_type=token"

        /** Extracts the access token from the sign-in redirect, or null if this is not one. */
        fun tokenFromRedirect(uri: Uri?): String? {
            if (uri == null || uri.scheme != REDIRECT_SCHEME || uri.host != REDIRECT_HOST) return null
            val fragment = uri.encodedFragment ?: return null
            return fragment.split('&')
                .map { it.split('=', limit = 2) }
                .firstOrNull { it.size == 2 && it[0] == "access_token" }
                ?.get(1)
                ?.let { Uri.decode(it) }
                ?.takeIf { it.isNotBlank() }
        }
    }
}
