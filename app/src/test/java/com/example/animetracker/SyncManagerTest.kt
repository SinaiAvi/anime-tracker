package com.example.animetracker

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.animetracker.data.database.AnimeDatabase
import com.example.animetracker.data.network.AniListApi
import com.example.animetracker.data.network.AniListListEntry
import com.example.animetracker.data.network.AniListMedia
import com.example.animetracker.data.network.AniListTitle
import com.example.animetracker.data.network.AniListUser
import com.example.animetracker.data.repository.AnimeRepositoryImpl
import com.example.animetracker.data.sync.AniListSyncApi
import com.example.animetracker.data.sync.AuthExpiredException
import com.example.animetracker.data.sync.AuthStore
import com.example.animetracker.data.sync.SyncManager
import com.example.animetracker.data.sync.SyncState
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.WatchStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fake AniList: an in-memory list per user. */
private class FakeAniList : AniListSyncApi {
    data class Entry(val id: Int, val mediaId: Int, var status: String, var progress: Int)

    val entries = linkedMapOf<Int, Entry>() // by mediaId
    var nextId = 1000
    var tokenValid = true
    val saved = mutableListOf<Pair<Int, Int>>()   // mediaId to progress
    val deleted = mutableListOf<Int>()           // entry ids

    fun put(mediaId: Int, status: String, progress: Int): Entry =
        Entry(nextId++, mediaId, status, progress).also { entries[mediaId] = it }

    private fun check() { if (!tokenValid) throw AuthExpiredException() }

    override suspend fun viewer(token: String) = AniListUser(42, "tester").also { check() }

    override suspend fun listChunk(token: String, userId: Int, chunk: Int): Pair<List<AniListListEntry>, Boolean> {
        check()
        val list = entries.values.map {
            AniListListEntry(it.id, it.mediaId, it.status, it.progress, media = media(it.mediaId))
        }
        return list to false
    }

    override suspend fun saveEntry(token: String, mediaId: Int, status: String, progress: Int): Int {
        check()
        saved += mediaId to progress
        val e = entries[mediaId] ?: put(mediaId, status, progress)
        e.status = status; e.progress = progress
        return e.id
    }

    override suspend fun deleteEntry(token: String, entryId: Int) {
        check()
        deleted += entryId
        entries.values.removeAll { it.id == entryId }
    }

    companion object {
        fun media(id: Int) = AniListMedia(
            id = id, title = AniListTitle("Show $id", "Show $id"), synonyms = emptyList(), description = null,
            coverImage = null, bannerImage = null, episodes = 12, format = "TV", seasonYear = 2020,
            season = "SPRING", averageScore = 80
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SyncManagerTest {
    private lateinit var db: AnimeDatabase
    private lateinit var repo: AnimeRepositoryImpl
    private lateinit var auth: AuthStore
    private lateinit var remote: FakeAniList
    private lateinit var sync: SyncManager

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AnimeDatabase::class.java).allowMainThreadQueries().build()
        repo = AnimeRepositoryImpl(AniListApi.create(), db)
        auth = AuthStore(context)
        auth.clear()
        remote = FakeAniList()
        sync = SyncManager(db, remote, auth, { repo.mapMediaToAnime(it) }, TestScope(), uploadDelayMs = 0)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun anime(id: Int, episodes: Int? = 12) =
        Anime(aniListId = id, titleRomaji = "Show $id", titleEnglish = "Show $id", episodes = episodes, format = "TV")

    private suspend fun local(id: Int) = db.animeDao().getAnimeByAniListId(id)

    @Test
    fun `first sign-in merges both lists, furthest progress wins`() = runBlocking {
        repo.updateUserState(anime(1), prune = true) { it.copy(watchedEpisodes = 3, watchStatus = WatchStatus.WATCHING) }
        repo.updateUserState(anime(3), prune = true) { it.copy(watchedEpisodes = 1, watchStatus = WatchStatus.WATCHING) }
        remote.put(1, "CURRENT", 5)
        remote.put(2, "COMPLETED", 12)

        assertTrue(sync.signIn("token").isSuccess)

        assertEquals(5, local(1)!!.watchedEpisodes)               // remote was further along
        assertEquals("COMPLETED", local(2)!!.watchStatus)          // pulled from AniList
        assertEquals(12, local(2)!!.watchedEpisodes)
        assertEquals(1, remote.entries[3]!!.progress)              // phone-only show uploaded
        assertNotNull(local(3)!!.remoteEntryId)
        assertTrue(db.animeDao().getPendingSync().isEmpty())
        assertEquals(SyncState.Idle, sync.state.value)
    }

    @Test
    fun `local change after sync is uploaded, not overwritten`() = runBlocking {
        remote.put(1, "CURRENT", 4)
        sync.signIn("token")

        repo.stepEpisode(anime(1), +1)
        assertTrue(local(1)!!.pendingSync)
        sync.sync(download = true)

        assertEquals(5, local(1)!!.watchedEpisodes)
        assertEquals(5, remote.entries[1]!!.progress)
        assertFalse(local(1)!!.pendingSync)
    }

    @Test
    fun `finishing the last episode marks completed on AniList`() = runBlocking {
        remote.put(1, "CURRENT", 11)
        sync.signIn("token")
        repo.stepEpisode(anime(1), +1)
        sync.sync(download = false)
        assertEquals("COMPLETED", remote.entries[1]!!.status)
    }

    @Test
    fun `removing a synced show deletes it on AniList`() = runBlocking {
        val entry = remote.put(1, "PLANNING", 0)
        sync.signIn("token")

        repo.updateUserState(anime(1), prune = true) { it.copy(watchStatus = null, watchedEpisodes = 0) }
        assertNotNull("tombstone kept until synced", local(1))
        sync.sync(download = true)

        assertEquals(listOf(entry.id), remote.deleted)
        assertNull(local(1))
    }

    @Test
    fun `show removed on another device is removed here`() = runBlocking {
        remote.put(1, "CURRENT", 2)
        sync.signIn("token")
        remote.entries.remove(1)

        sync.sync(download = true)
        assertNull(local(1))
    }

    @Test
    fun `expired token signs out but keeps the list`() = runBlocking {
        remote.put(1, "CURRENT", 2)
        sync.signIn("token")
        remote.tokenValid = false

        sync.sync(download = true)
        assertTrue(sync.state.value is SyncState.Error)
        assertNull(auth.account.first())
        assertEquals(2, local(1)!!.watchedEpisodes)
    }

    @Test
    fun `status mapping round-trips`() {
        WatchStatus.values().forEach { assertEquals(it, WatchStatus.fromAniList(it.toAniList())) }
        assertEquals(WatchStatus.WATCHING, WatchStatus.fromAniList("REPEATING"))
    }

    @Test
    fun `sign-in redirect token is parsed`() {
        val uri = android.net.Uri.parse("animetracker://anilist-auth#access_token=abc.def&token_type=Bearer&expires_in=31536000")
        assertEquals("abc.def", AuthStore.tokenFromRedirect(uri))
        assertNull(AuthStore.tokenFromRedirect(android.net.Uri.parse("https://evil.example/#access_token=x")))
    }
}
