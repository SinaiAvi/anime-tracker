package com.example.animetracker

import android.app.Application
import com.example.animetracker.data.notify.AiringChecker
import com.example.animetracker.data.notify.BackgroundChecks
import com.example.animetracker.data.pclink.HttpPcApi
import com.example.animetracker.data.pclink.PcApi
import com.example.animetracker.data.pclink.PcBusy
import com.example.animetracker.data.pclink.PcDownloadResult
import com.example.animetracker.data.pclink.PcDownloaded
import com.example.animetracker.data.pclink.PcEpisodeFile
import com.example.animetracker.data.pclink.PcLinkConfig
import com.example.animetracker.data.pclink.PcLinkException
import com.example.animetracker.data.pclink.PcFound
import com.example.animetracker.data.pclink.PcPairState
import com.example.animetracker.data.pclink.PcLinkRepository
import com.example.animetracker.data.pclink.PcLinkStore
import com.example.animetracker.data.pclink.PcStatus
import com.example.animetracker.data.pclink.QueuedPosition
import com.example.animetracker.data.pclink.Requested
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.player.PcPlayerActivity
import com.example.animetracker.ui.components.PcMark
import com.example.animetracker.ui.components.pcEpisodeCount
import com.example.animetracker.ui.components.pcMark
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** In-memory pairing / asked-for store. */
private class MemStore : PcLinkStore(null) {
    val cfg = MutableStateFlow<PcLinkConfig?>(null)
    var host: String? = null
    var req = listOf<Requested>()
    override val config = cfg
    override suspend fun currentConfig() = cfg.value
    override suspend fun save(config: PcLinkConfig?) { cfg.value = config }
    override suspend fun lastHost() = host
    override suspend fun setLastHost(host: String) { this.host = host }
    override suspend fun requested() = req
    override suspend fun setRequested(list: List<Requested>) { req = list }
    var positions = listOf<QueuedPosition>()
    override suspend fun queuedPositions() = positions
    override suspend fun setQueuedPositions(list: List<QueuedPosition>) { positions = list }
    var who = ""
    var names = listOf<String>()
    override suspend fun watcher() = who
    override suspend fun setWatcher(who: String) { this.who = who }
    override suspend fun profiles() = names
    override suspend fun setProfiles(names: List<String>) { this.names = names }
}

/** A PC reachable only at [up]; [token] must match. */
private class FakePc(var up: Set<String>, val token: String = "abcdefghjkmnpqrs") : PcApi {
    val shows = mutableMapOf<Int, MutableMap<Int, PcEpisodeFile>>()
    val busy = mutableListOf<PcBusy>()
    val asked = mutableListOf<Triple<Int, List<Int>, Boolean>>()
    val hits = mutableListOf<String>()

    private fun check(base: String, t: String) {
        hits += base
        if (up.none { base.contains("//$it:") }) throw java.io.IOException("unreachable $base")
        if (t != token) throw PcLinkException("wrong code", true)
    }

    override suspend fun hello(base: String, token: String): String { check(base, token); return "MY-PC" }
    override suspend fun downloaded(base: String, token: String): PcDownloaded {
        check(base, token); return PcDownloaded(shows.mapValues { it.value.toMap() }, busy.toList())
    }
    override suspend fun status(base: String, token: String): PcStatus {
        check(base, token); return PcStatus(false, 5, emptyList(), emptyList(), emptyList())
    }
    override suspend fun download(base: String, token: String, aniListId: Int, episodes: List<Int>, season: Boolean,
                                  title: String): PcDownloadResult {
        check(base, token)
        asked += Triple(aniListId, episodes, season)
        val have = shows[aniListId].orEmpty().keys
        val todo = episodes.filter { it !in have }
        todo.forEach { busy += PcBusy(aniListId, it, "line", null) }
        return PcDownloadResult(true, todo, episodes.filter { it in have }, emptyList(), emptyList(), "ok")
    }

    // a TV: found by ping, paired by "Allow" on the PC, AniList from the PC
    var answer = "ok"            // what the PC user clicks: ok / denied / (never) waiting
    var polls = 0
    val pairAsked = mutableListOf<String>()
    var anilist: String? = "anilist-token"
    override suspend fun ping(base: String): String? = if (up.any { base.contains("//$it:") }) "MY-PC" else null
    override suspend fun pairRequest(base: String, device: String): String {
        if (up.none { base.contains("//$it:") }) throw java.io.IOException("unreachable")
        pairAsked += device; return "req1"
    }
    override suspend fun pairState(base: String, request: String): PcPairState {
        polls++
        if (polls < 3) return PcPairState("waiting", null)
        return if (answer == "ok") PcPairState("ok",
            "animetracker://pc-link?n=MY-PC&p=9615&h=10.9.9.9,100.101.102.103&t=$token") else PcPairState(answer, null)
    }
    override suspend fun anilistToken(base: String, token: String): String? { check(base, token); return anilist }

    val positions = mutableListOf<String>()
    override suspend fun setPosition(base: String, token: String, aniListId: Int, episode: Int, posSec: Double,
                                     durSec: Double, final: Boolean, who: String, at: Long) {
        check(base, token)
        positions += "$aniListId/$episode@${posSec.toInt()} who=$who late=${at > 0}"
    }
    var household = listOf("Avi", "Dana")
    override suspend fun profiles(base: String, token: String): List<String> { check(base, token); return household }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PcLinkTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val home = "192.168.1.20"
    private val tailscale = "100.101.102.103"
    private val cfg = PcLinkConfig("MY-PC", listOf(home, tailscale), 9615, "abcdefghjkmnpqrs")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun pairingLinkFromThePcIsParsed() {
        val c = PcLinkConfig.parse(
            "animetracker://pc-link?n=MY-PC&p=9615&h=192.168.1.20,100.101.102.103&t=abcdefghjkmnpqrs")
        assertEquals(cfg, c)
        assertEquals(c, PcLinkConfig.parse(c!!.toLink()))
        assertEquals("http://192.168.1.20:9615", c.baseUrl(home))
        assertNull(PcLinkConfig.parse("animetracker://anilist-auth#access_token=x"))
        assertNull(PcLinkConfig.parse("animetracker://pc-link?n=x&p=9615&t=abcdefghjk"))      // no address
        assertNull(PcLinkConfig.parse("animetracker://pc-link?h=1.2.3.4&t=short"))            // code too short
        assertNull(PcLinkConfig.parse("https://evil.example/pc-link?h=1.2.3.4&t=abcdefghjk"))
        assertNull(PcLinkConfig.parse("animetracker://pc-link?h=1.2.3.4/x?y&t=abcdefghjk"))  // odd host dropped
        assertTrue(PcLinkConfig.isTailscale(tailscale))
        assertFalse(PcLinkConfig.isTailscale(home))
        assertFalse(PcLinkConfig.isTailscale("100.200.1.1"))
        val typed = PcLinkConfig.manual("192.168.1.20, 100.101.102.103", "", "abcdefghjkmnpqrs")
        assertEquals(listOf(home, tailscale), typed?.hosts)
        assertEquals(9615, typed?.port)
        assertNull(PcLinkConfig.manual("", "9615", "abcdefghjkmnpqrs"))
    }

    /** The PC's own QR code (written by the PC test `tests/test_phone.py`) decodes to a working link. */
    @Test
    fun pcQrCodeDecodes() {
        val text = javaClass.classLoader!!.getResource("pc_link_qr.txt")!!.readText().trimEnd().lines()
        val link = text.first()
        val rows = text.drop(1)
        val n = rows.size
        val scale = 8
        val quiet = 4
        val size = (n + quiet * 2) * scale
        val px = IntArray(size * size) { 0xFFFFFFFF.toInt() }
        for (y in 0 until n) for (x in 0 until n) if (rows[y][x] == '#') {
            for (dy in 0 until scale) for (dx in 0 until scale)
                px[((y + quiet) * scale + dy) * size + (x + quiet) * scale + dx] = 0xFF000000.toInt()
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, px)))
        val decoded = QRCodeReader().decode(bitmap).text
        assertEquals(link, decoded)
        assertEquals(cfg, PcLinkConfig.parse(decoded))
    }

    /** JSON exactly as the PC sends it (see tests/test_phone.py). */
    @Test
    fun pcJsonIsRead() {
        val d = HttpPcApi.parseDownloaded(JSONObject("""{"shows": {"7": {"2": {"size": 1024000, "name": "Rock S01E02.mp4"}}},
            "busy": [{"id": 7, "ep": 5, "state": "downloading", "progress": 0.25},
                     {"id": 7, "ep": 3, "state": "line", "progress": null}, {"id": null, "ep": null, "state": "line"}]}"""))
        assertEquals(mapOf(7 to mapOf(2 to PcEpisodeFile(1024000, "Rock S01E02.mp4"))), d.shows)
        assertEquals(listOf(PcBusy(7, 5, "downloading", 0.25), PcBusy(7, 3, "line", null)), d.busy)
        val r = HttpPcApi.parseDownloadResult(JSONObject("""{"ok": true, "asked": [3, 4], "onPc": [2], "waiting": [5],
            "notOut": [6], "message": "2 episodes into the PC's download line."}"""))
        assertEquals(listOf(3, 4), r.asked)
        assertEquals(listOf(6), r.notOut)
        val s = HttpPcApi.parseStatus(JSONObject("""{"auto": true, "paused": false, "chromeSeenAgo": null,
            "inChrome": [{"label": "Rock episode 3", "id": 7, "ep": 3, "since": 1}],
            "line": [{"id": null, "ep": null, "label": "Rock episode 4"}],
            "history": [{"time": 5, "label": "Rock episode 1", "text": "downloading", "ok": true}]}"""))
        assertNull(s.chromeSeenAgo)
        assertEquals(listOf("Rock episode 3"), s.inChrome)
        assertEquals(listOf("Rock episode 4"), s.line)
        assertTrue(s.history.single().ok)
    }

    @Test
    fun findsThePcAtHomeOrThroughTailscale() = runBlocking {
        val store = MemStore()
        val pc = FakePc(up = setOf(tailscale))           // away from home: only Tailscale answers
        val repo = PcLinkRepository(store, pc, scope)
        assertTrue(repo.pair(cfg).isSuccess)
        assertEquals(tailscale, store.host)
        assertEquals(cfg, store.cfg.value)
        assertTrue(repo.state.value.connected)

        pc.up = setOf(home)                               // back home: Tailscale address no longer answers
        assertTrue(repo.refresh())
        assertEquals(home, repo.state.value.host)
        assertEquals("http://192.168.1.20:9615/api/file/7/2?hz=0", repo.fileUrl(7, 2))
        repo.screenHz = 120f                              // the PC sends the 4K copy that fits a 120 Hz screen
        assertEquals("http://192.168.1.20:9615/api/file/7/2?hz=120", repo.fileUrl(7, 2))
        assertEquals("http://192.168.1.20:9615/api/file/7/2?hz=120&original=1", repo.fileUrl(7, 2, original = true))

        pc.up = emptySet()                                // PC off
        assertFalse(repo.refresh())
        assertFalse(repo.state.value.connected)
        assertTrue(repo.state.value.error!!.contains("MY-PC"))
    }

    @Test
    fun positionsWhileThePcIsAwayAreKeptAndSentLater() = runBlocking {
        val store = MemStore()
        val pc = FakePc(up = setOf(home))
        val repo = PcLinkRepository(store, pc, scope)
        assertTrue(repo.pair(cfg).isSuccess)
        repo.sendPosition(7, 2, 60_000, 1_400_000, false, "Avi+Dana")
        assertEquals(listOf("7/2@60 who=Avi+Dana late=false"), pc.positions)   // reachable: sent at once

        pc.up = emptySet()                                // the PC is off: kept (the newest per episode)
        repo.sendPosition(7, 2, 300_000, 1_400_000, false)
        repo.sendPosition(7, 2, 1_300_000, 1_400_000, true, "Dana")
        repo.sendPosition(7, 3, 10_000, 1_400_000, true)
        assertEquals(listOf("7/2@1300", "7/3@10"), store.positions.map { "${it.aniListId}/${it.episode}@${it.posSec.toInt()}" })
        assertEquals(QueuedPosition(7, 2, 1300.0, 1400.0, true, store.positions[0].at, "Dana"),
            QueuedPosition.decode(store.positions[0].encode()))

        pc.up = setOf(home)                               // back: sent with their own time, then forgotten
        assertTrue(repo.refresh())
        assertEquals(listOf("7/2@1300 who=Dana late=true", "7/3@10 who= late=true"), pc.positions.drop(1))
        assertTrue(store.positions.isEmpty())
    }

    @Test
    fun householdNamesFromThePcAndKeptForWhenItIsAway() = runBlocking {
        val store = MemStore()
        val pc = FakePc(up = setOf(home))
        val repo = PcLinkRepository(store, pc, scope)
        assertTrue(repo.pair(cfg).isSuccess)
        assertEquals(listOf("Avi", "Dana"), repo.profiles())
        pc.up = emptySet()
        assertEquals(listOf("Avi", "Dana"), repo.profiles())   // the last names known
        repo.setWatcher("Avi+Dana")
        assertEquals("Avi+Dana", repo.watcher())
    }

    @Test
    fun tvFindsThePcAndLinksWhenAllowedOnThePc() = runBlocking {
        val store = MemStore()
        val pc = FakePc(up = setOf(home))
        val repo = PcLinkRepository(store, pc, scope)
        val found = repo.discover(listOf("192.168.1.", "10.0.0."))
        assertEquals(listOf(PcFound(home, 9615, "MY-PC")), found)

        var waiting = false
        val r = repo.pairByAsking(found.single(), "Living room TV", onWaiting = { waiting = true }, pollMs = 1)
        assertTrue(r.exceptionOrNull()?.message ?: "", r.isSuccess)
        assertTrue(waiting)
        assertEquals(listOf("Living room TV"), pc.pairAsked)
        // the address the TV found the PC at goes first (the PC's own list started with another network)
        assertEquals(listOf(home, "10.9.9.9", tailscale), store.cfg.value!!.hosts)
        assertEquals("abcdefghjkmnpqrs", store.cfg.value!!.token)
        assertTrue(repo.state.value.connected)
        assertEquals("anilist-token", repo.anilistToken())
        pc.anilist = null
        assertNull(repo.anilistToken())

        val pc2 = FakePc(up = setOf(home)).apply { answer = "denied" }
        val store2 = MemStore()
        val r2 = PcLinkRepository(store2, pc2, scope).pairByAsking(PcFound(home, 9615, "MY-PC"), "TV", pollMs = 1)
        assertTrue(r2.exceptionOrNull()!!.message!!.contains("said no"))
        assertNull(store2.cfg.value)
    }

    @Test
    fun pcWithANewAddressOnThisNetworkIsFoundAgain() = runBlocking {
        val store = MemStore()
        val pc = FakePc(up = setOf(home))
        val repo = PcLinkRepository(store, pc, scope)
        repo.localPrefixes = { listOf("192.168.1.") }
        assertTrue(repo.pair(cfg).isSuccess)
        pc.up = setOf("192.168.1.57")                    // cable out, Wi-Fi in: the router gave it another address
        assertTrue(repo.refresh())
        assertEquals("192.168.1.57", repo.state.value.host)
        assertEquals(listOf("192.168.1.57", home, tailscale), store.cfg.value!!.hosts)
        assertEquals("abcdefghjkmnpqrs", store.cfg.value!!.token)

        // another Video Capture on the network (not ours: our code is refused there) is never taken
        val store2 = MemStore()
        val other = FakePc(up = setOf(home), token = "zzzzzzzzzzzzzzzz")
        val repo2 = PcLinkRepository(store2, other, scope)
        repo2.localPrefixes = { listOf("192.168.1.") }
        store2.save(cfg)
        other.up = setOf("192.168.1.80")
        assertFalse(repo2.refresh())
        assertEquals(cfg.hosts, store2.cfg.value!!.hosts)
    }

    @Test
    fun tvThatCantDecode4k144AsksForTheOtherCopies() = runBlocking {
        val repo = PcLinkRepository(MemStore(), FakePc(up = setOf(home)), scope)
        assertTrue(repo.pair(cfg).isSuccess)
        repo.screenHz = 120f
        repo.decodes4k144 = false
        assertEquals("http://192.168.1.20:9615/api/file/7/2?hz=120&smooth=0", repo.fileUrl(7, 2))
        repo.decodes4k = false
        assertEquals("http://192.168.1.20:9615/api/file/7/2?hz=120&smooth=0&original=1", repo.fileUrl(7, 2))
    }

    @Test
    fun theAddressUsedIsShownAfterARestart() = runBlocking {
        val store = MemStore()
        store.save(cfg)
        store.setLastHost(home)                           // app restarted: the last working address is known
        val repo = PcLinkRepository(store, FakePc(up = setOf(home)), scope)
        assertTrue(repo.refresh())
        assertEquals(home, repo.state.value.host)         // "Connected via 192.168.1.20", not "via null"
    }

    @Test
    fun wrongCodeIsNotSaved() = runBlocking {
        val store = MemStore()
        val repo = PcLinkRepository(store, FakePc(up = setOf(home)), scope)
        val r = repo.pair(cfg.copy(token = "zzzzzzzzzzzzzzzz"))
        assertTrue(r.isFailure)
        assertTrue((r.exceptionOrNull() as PcLinkException).unauthorized)
        assertNull(store.cfg.value)
        // unreachable (not refused): kept, it works once home
        val repo2 = PcLinkRepository(store, FakePc(up = emptySet()), scope)
        assertTrue(repo2.pair(cfg).isFailure)
        assertEquals(cfg, store.cfg.value)
    }

    @Test
    fun askedEpisodesNotifyOnceWhenOnThePc() = runBlocking {
        val store = MemStore()
        val pc = FakePc(up = setOf(home))
        var now = 1_000_000L
        val repo = PcLinkRepository(store, pc, scope, now = { now })
        val finished = mutableListOf<Requested>()
        repo.onFinished = { finished += it }
        repo.pair(cfg)
        pc.shows[7] = mutableMapOf(2 to PcEpisodeFile(10, "a.mp4"))

        val r = repo.requestDownload(7, "Rock", listOf(2, 3, 4)).getOrThrow()
        assertEquals(listOf(3, 4), r.asked)
        assertEquals(Triple(7, listOf(2, 3, 4), false), pc.asked.single())
        assertEquals(setOf(7 to 3, 7 to 4), repo.state.value.requested)
        assertEquals(PcMark.BUSY, pcMark(repo.state.value, 7, 3))
        assertEquals(PcMark.ON_PC, pcMark(repo.state.value, 7, 2))
        assertEquals(PcMark.NONE, pcMark(repo.state.value, 7, 9))

        pc.busy.removeAll { it.episode == 3 }
        pc.shows[7]!![3] = PcEpisodeFile(20, "b.mp4")    // the PC finished episode 3
        repo.refresh()
        assertEquals(listOf(3), finished.map { it.episode })
        assertEquals("Rock", finished.single().title)
        repo.refresh()
        assertEquals(1, finished.size)                    // notified once
        assertEquals(setOf(7 to 4), repo.state.value.requested)

        pc.busy.clear()                                   // episode 4 failed on the PC and is forgotten there
        now += 4 * 86_400_000L
        repo.refresh()
        assertTrue(store.req.isEmpty())                   // dropped after 3 days
    }

    @Test
    fun requestsWhilePcIsAsleepAreSentWhenItWakes() = runBlocking {
        val store = MemStore()
        val pc = FakePc(up = setOf(home))
        val repo = PcLinkRepository(store, pc, scope)
        val pending = mutableListOf<Boolean>()
        repo.onPending = { pending += it }
        val finished = mutableListOf<Requested>()
        repo.onFinished = { finished += it }
        repo.pair(cfg)
        assertEquals(false, pending.last())                // nothing asked: no background checks

        pc.up = emptySet()                                  // PC asleep
        val r = repo.requestDownload(7, "Rock", listOf(3)).getOrThrow()
        assertTrue(r.queued)
        assertTrue(r.message.contains("as soon as it's on"))
        assertTrue(pc.asked.isEmpty())
        assertEquals(listOf(Requested(7, 3, "Rock", store.req.single().at, sent = false)), store.req)
        assertEquals(true, pending.last())                 // background checks on
        assertEquals(PcMark.ASKED, pcMark(repo.state.value, 7, 3))
        repo.requestDownload(8, "Jazz", emptyList(), season = true).getOrThrow()   // whole season, queued
        assertFalse(repo.refresh())                         // still asleep: kept
        assertEquals(2, store.req.size)

        pc.up = setOf(home)                                 // PC wakes up
        assertTrue(repo.refresh())
        assertEquals(setOf(Triple(7, listOf(3), false), Triple(8, emptyList<Int>(), true)), pc.asked.toSet())
        assertTrue(store.req.all { it.sent })
        assertEquals(listOf(7 to 3), store.req.map { it.aniListId to it.episode })   // season: PC had nothing to add
        assertEquals(PcMark.BUSY, pcMark(repo.state.value, 7, 3))

        pc.busy.clear()
        pc.shows[7] = mutableMapOf(3 to PcEpisodeFile(5, "c.mp4"))
        repo.refresh()
        assertEquals(listOf(3), finished.map { it.episode })
        assertTrue(store.req.isEmpty())
        assertEquals(false, pending.last())                // nothing left: background checks stop
    }

    @Test
    fun requestFormatIsReadBack() {
        val r = Requested(7, 3, "Rock | Roll", 99L, sent = false)
        assertEquals(r.copy(title = "Rock / Roll"), Requested.decode(r.encode()))
        assertEquals(Requested(7, 3, "Old", 99L, sent = true), Requested.decode("7|3|99|Old"))   // older format
    }

    @Test
    fun savedOnThePhone() {
        val dir = kotlin.io.path.createTempDirectory("offline").toFile()
        val store = com.example.animetracker.data.offline.OfflineStore(dir)
        java.io.File(dir, "7_3.mkv").writeText("x")
        java.io.File(dir, "7_4.mkv.part").writeText("half")       // still copying: not saved yet
        java.io.File(dir, "notes.txt").writeText("?")
        store.refresh()
        assertEquals(setOf(3), store.saved.value[7]?.keys)
        assertNotNull(store.file(7, 3))
        assertNull(store.file(7, 4))
        assertEquals("mp4", com.example.animetracker.data.offline.OfflineStore.ext("תלתן S02E08.MP4"))
        assertEquals("mkv", com.example.animetracker.data.offline.OfflineStore.ext(null))
        store.delete(7, 4)
        assertFalse(java.io.File(dir, "7_4.mkv.part").exists())
        store.delete(7, 3)
        assertNull(store.file(7, 3))
        dir.deleteRecursively()
    }

    @Test
    fun episodeBoxesAndWatchedRule() {
        val anime = Anime(aniListId = 7, titleRomaji = "Rock", episodes = null, watchedEpisodes = 3)
        val st = com.example.animetracker.data.pclink.PcLinkState(config = cfg,
            downloaded = mapOf(7 to mapOf(6 to PcEpisodeFile(1, "x"))))
        assertEquals(6, pcEpisodeCount(anime, st))
        assertEquals(12, pcEpisodeCount(anime.copy(episodes = 12), st))
        // My List badge: on the PC, and how many after your progress
        val st2 = st.copy(downloaded = mapOf(7 to mapOf(2 to PcEpisodeFile(1, "a"), 4 to PcEpisodeFile(1, "b"),
            5 to PcEpisodeFile(1, "c"))))
        assertEquals("⬇ 3 on PC · 2 new", com.example.animetracker.ui.components.pcBadge(anime, st2))
        assertEquals("⬇ 3 on PC", com.example.animetracker.ui.components.pcBadge(anime.copy(watchedEpisodes = 5), st2))
        assertNull(com.example.animetracker.ui.components.pcBadge(anime.copy(aniListId = 8), st2))
        // intro times from the PC
        val segs = HttpPcApi.parseSegments(JSONObject("""{"segments": [{"type": "intro", "start": 60.0, "end": 150.0},
            {"type": "credits", "start": 1300, "end": 1290}], "mal": 55}"""))
        assertEquals(listOf(com.example.animetracker.data.pclink.PcSegment("intro", 60.0, 150.0)), segs)
        assertTrue(PcPlayerActivity.isWatched(20 * 60_000L, 23 * 60_000L))
        assertFalse(PcPlayerActivity.isWatched(10 * 60_000L, 23 * 60_000L))
        assertFalse(PcPlayerActivity.isWatched(50_000L, 55_000L))   // short clip
        // resume: the newer stop wins (phone stopped at 0:11 at t=2000 s; PC at 8:00 at t=3000 s)
        assertEquals(480_000L, PcPlayerActivity.startAt(11_000L, 2_000_000L, 480.0, 3_000L))
        assertEquals(11_000L, PcPlayerActivity.startAt(11_000L, 4_000_000L, 480.0, 3_000L))
        assertEquals(11_000L, PcPlayerActivity.startAt(11_000L, 2_000_000L, null, null))       // PC off
        assertEquals(0L, PcPlayerActivity.startAt(11_000L, 2_000_000L, 1300.0, 3_000L, pcWatched = true))
    }

    @Test
    fun airingScheduleIsRead() {
        val (items, more) = AiringChecker.parse(JSONObject("""{"data": {"Page": {"pageInfo": {"hasNextPage": false},
            "airingSchedules": [{"episode": 8, "airingAt": 1700000000,
              "media": {"id": 7, "title": {"romaji": "Rokku", "english": null}}}]}}}"""))
        assertFalse(more)
        assertEquals(7, items.single().aniListId)
        assertEquals("Rokku", items.single().title)
        assertEquals(8, items.single().episode)
        assertNull(AiringChecker.window(0, 1000))                         // first run: from now on
        assertEquals(500L..1000L, AiringChecker.window(500, 1000))
        assertEquals((1_000_000L - 172_800L)..1_000_000L, AiringChecker.window(10, 1_000_000))   // max 2 days back
        assertNotNull(AiringChecker.QUERY)
        // announced at 08:00 and 20:00 only
        val tz = java.util.TimeZone.getTimeZone("Asia/Jerusalem")
        fun at(d: Int, h: Int, m: Int) = java.util.Calendar.getInstance(tz).apply { clear(); set(2026, 10, d, h, m, 0) }.timeInMillis / 1000
        assertFalse(AiringChecker.slotPassed(at(24, 8, 10), at(24, 19, 55), tz))   // 08:10 -> 19:55
        assertTrue(AiringChecker.slotPassed(at(24, 19, 55), at(24, 20, 20), tz))   // 20:00 passed
        assertFalse(AiringChecker.slotPassed(at(24, 20, 20), at(24, 20, 50), tz))
        assertTrue(AiringChecker.slotPassed(at(24, 21, 0), at(25, 8, 5), tz))      // overnight -> 08:00
        assertTrue(AiringChecker.slotPassed(at(22, 9, 0), at(24, 7, 0), tz))       // phone off for days
        assertFalse(AiringChecker.slotPassed(0, at(24, 9, 0), tz))                 // first run
        // the alarm: next 08:00 / 20:00
        assertEquals(at(24, 20, 0) * 1000, BackgroundChecks.nextSlot(at(24, 9, 30) * 1000, tz))
        assertEquals(at(25, 8, 0) * 1000, BackgroundChecks.nextSlot(at(24, 20, 0) * 1000, tz))
        assertEquals(at(24, 8, 0) * 1000, BackgroundChecks.nextSlot(at(24, 7, 59) * 1000, tz))
    }

    @Test
    fun cleanSpace_selectsOnlyWhatItSays() {
        val day = 86_400L
        val list = com.example.animetracker.data.pclink.PcClean.parseList(JSONObject("""{"drives":[{"drive":"C:","free":5,"size":9}],
            "items":[{"id":"a","show":"S","label":"S01E01","watched":true,"at":0,"size":10,"copies":40},
                     {"id":"b","show":"S","label":"S01E02","watched":true,"at":${90 * day},"size":10},
                     {"id":"c","show":"S","label":"S01E03","watched":false,"at":0,"size":10},
                     {"id":"d","show":"S","label":"S01E04","watched":true,"at":0,"size":10,"busy":true},
                     {"id":"e","show":"Movies","label":"Thor","watched":true,"at":0,"size":7,"orphan":true}]}"""))
        val pick = com.example.animetracker.data.pclink.PcClean
        assertEquals(setOf("a", "b", "e"), pick.watched(list.items, 100 * day))          // never unwatched, never in use
        assertEquals(setOf("a", "e"), pick.watched(list.items, 100 * day, days = 30))
        assertEquals(setOf("a", "e"), pick.watched(list.items, 100 * day, keep = 1))     // the last watched one stays
        assertEquals(listOf(50L, 40L), listOf(list.items[0].frees(false), list.items[0].frees(true)))
        assertEquals(listOf(7L, 0L), listOf(list.items[4].frees(true), list.items[1].frees(true)))
        assertEquals("C:", list.drives[0].name)
        val r = pick.parseResult(JSONObject("""{"deleted":2,"freed":100,"failed":[{"label":"X","why":"in use"}]}"""))
        assertEquals(listOf("X: in use"), r.failed)
    }
}
