package com.example.animetracker.data.sync

import com.example.animetracker.data.network.AniListApi
import com.example.animetracker.data.network.AniListListEntry
import com.example.animetracker.data.network.AniListQueries
import com.example.animetracker.data.network.AniListRequest
import com.example.animetracker.data.network.AniListResponse
import com.example.animetracker.data.network.AniListUser
import kotlinx.coroutines.delay
import retrofit2.Response

/** The AniList account/list calls the sync needs (an interface so tests can fake it). */
interface AniListSyncApi {
    suspend fun viewer(token: String): AniListUser

    /** Returns the entries of one chunk and whether more chunks follow. */
    suspend fun listChunk(token: String, userId: Int, chunk: Int): Pair<List<AniListListEntry>, Boolean>

    /** Creates or updates the list entry; returns its AniList entry id. */
    suspend fun saveEntry(token: String, mediaId: Int, status: String, progress: Int): Int

    suspend fun deleteEntry(token: String, entryId: Int)
}

/** The AniList token was rejected (expired or revoked): the user must sign in again. */
class AuthExpiredException : Exception("AniList sign-in expired. Please sign in again.")

class AniListApiException(message: String) : Exception(message)

class RetrofitAniListSyncApi(private val api: AniListApi) : AniListSyncApi {

    override suspend fun viewer(token: String): AniListUser {
        val res = call { api.viewer(bearer(token), AniListRequest(AniListQueries.VIEWER_QUERY)) }
        return res.Viewer ?: throw AniListApiException("AniList did not return the signed-in user")
    }

    override suspend fun listChunk(token: String, userId: Int, chunk: Int): Pair<List<AniListListEntry>, Boolean> {
        val req = AniListRequest(
            AniListQueries.LIST_COLLECTION_QUERY,
            mapOf("userId" to userId, "chunk" to chunk, "perChunk" to PER_CHUNK)
        )
        val res = call { api.listCollection(bearer(token), req) }
        val collection = res.MediaListCollection
        val entries = collection?.lists.orEmpty().flatMap { it.entries.orEmpty() }
        return entries to (collection?.hasNextChunk == true)
    }

    override suspend fun saveEntry(token: String, mediaId: Int, status: String, progress: Int): Int {
        val req = AniListRequest(
            AniListQueries.SAVE_ENTRY_MUTATION,
            mapOf("mediaId" to mediaId, "status" to status, "progress" to progress)
        )
        val res = call { api.saveEntry(bearer(token), req) }
        return res.SaveMediaListEntry?.id ?: throw AniListApiException("AniList did not save the entry")
    }

    override suspend fun deleteEntry(token: String, entryId: Int) {
        val req = AniListRequest(AniListQueries.DELETE_ENTRY_MUTATION, mapOf("id" to entryId))
        try {
            call { api.deleteEntry(bearer(token), req) }
        } catch (e: AniListApiException) {
            // Already gone on AniList (deleted on another device): nothing left to do.
            if (e.message?.contains("not found", ignoreCase = true) != true) throw e
        }
    }

    private fun bearer(token: String) = "Bearer $token"

    /** Runs a request, waiting and retrying when AniList's rate limit (HTTP 429) is hit. */
    private suspend fun <T> call(request: suspend () -> Response<AniListResponse<T>>): T {
        repeat(MAX_ATTEMPTS) { attempt ->
            val res = request()
            if (res.code() == 429 && attempt < MAX_ATTEMPTS - 1) {
                val waitSec = res.headers()["Retry-After"]?.toLongOrNull() ?: 60L
                delay(waitSec.coerceIn(1, 120) * 1000)
                return@repeat
            }
            if (res.code() == 401) throw AuthExpiredException()
            val body = res.body()
            val errors = body?.errors ?: emptyList()
            if (errors.any { it.message.contains("Invalid token", ignoreCase = true) || it.message.contains("Unauthorized", ignoreCase = true) }) {
                throw AuthExpiredException()
            }
            if (!res.isSuccessful) {
                val text = res.errorBody()?.string().orEmpty()
                if (res.code() == 400 && text.contains("Invalid token", ignoreCase = true)) throw AuthExpiredException()
                throw AniListApiException(
                    if (text.contains("not found", ignoreCase = true)) "not found" else "AniList error ${res.code()}"
                )
            }
            if (errors.isNotEmpty()) throw AniListApiException(errors.joinToString { it.message })
            return body?.data ?: throw AniListApiException("Empty AniList response")
        }
        throw AniListApiException("AniList is rate-limiting requests; try again in a minute")
    }

    private companion object {
        const val PER_CHUNK = 500
        const val MAX_ATTEMPTS = 3
    }
}
