package com.example.animetracker.data.pclink

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PcLinkState(
    val config: PcLinkConfig? = null,
    /** The address that answered last (home network or Tailscale). */
    val host: String? = null,
    val connected: Boolean = false,
    val checking: Boolean = false,
    val error: String? = null,
    val downloaded: Map<Int, Map<Int, PcEpisodeFile>> = emptyMap(),
    val busy: Map<Pair<Int, Int>, PcBusy> = emptyMap(),
    /** Asked for from this phone, not on the PC yet. */
    val requested: Set<Pair<Int, Int>> = emptySet(),
    val status: PcStatus? = null,
    val updatedAt: Long = 0L,
    /** The PC's "play the 4K copy when there is one" setting. */
    val play4k: Boolean = true
) {
    val linked: Boolean get() = config != null

    fun onPc(aniListId: Int): Map<Int, PcEpisodeFile> = downloaded[aniListId].orEmpty()
}

/**
 * The phone's view of the PC: which episodes are downloaded there, what it is working on, and asking it to
 * download. Nothing runs on the PC on its own - the phone asks (every minute while the app is open, more
 * often while something it asked for is pending; every ~30 min in the background via WorkManager).
 */
class PcLinkRepository(
    private val store: PcLinkStore,
    private val api: PcApi,
    private val scope: CoroutineScope,
    private val now: () -> Long = { System.currentTimeMillis() },
    /** Episodes the phone asked for that are now on the PC (-> "downloaded" notification). */
    var onFinished: suspend (List<Requested>) -> Unit = {},
    /** Called with true while asked-for episodes are pending (background checks run only then). */
    var onPending: (Boolean) -> Unit = {}
) {
    private val _state = MutableStateFlow(PcLinkState())
    val state: StateFlow<PcLinkState> = _state.asStateFlow()
    private val mutex = Mutex()
    private var poller: Job? = null

    init {
        scope.launch {
            store.config.collect { cfg ->
                _state.update { if (it.config == cfg) it else PcLinkState(config = cfg) }
                if (cfg != null) refresh()
            }
        }
    }

    /** Links this phone to the PC (after scanning its QR code): checks it answers, then saves it. */
    suspend fun pair(config: PcLinkConfig): Result<String> {
        val found = findHost(config, null)
        val err = found.exceptionOrNull()
        if (err != null) {
            // not reachable from here (e.g. away from home without Tailscale): keep it, it works once home
            if (!(err is PcLinkException && err.unauthorized)) store.save(config)
            return Result.failure(err)
        }
        return found.map { (host, name) ->
            val named = if (config.name == "PC" || config.name.isBlank()) config.copy(name = name) else config
            store.save(named)
            store.setLastHost(host)
            _state.update { PcLinkState(config = named, host = host, connected = true) }
            refresh()
            named.name
        }
    }

    /**
     * Video Capture PCs on these networks (prefixes like "192.168.1."; port [port]): pings every address at once,
     * ~2 s. For a TV, which has no camera for the QR code.
     */
    suspend fun discover(prefixes: List<String>, port: Int = PcLinkConfig.DEFAULT_PORT): List<PcFound> =
        kotlinx.coroutines.coroutineScope {
            val gate = kotlinx.coroutines.sync.Semaphore(48)
            prefixes.distinct().flatMap { pre -> (1..254).map { "$pre$it" } }.map { host ->
                async {
                    gate.withPermit {
                        api.ping("http://$host:$port")?.let { PcFound(host, port, it) }
                    }
                }
            }.awaitAll().filterNotNull()
        }

    /**
     * Asks [pc] to link this device: the PC shows "Allow?"; waits (≤ 3 min) for the answer, then links with the
     * link the PC hands over (the same as its QR code). [onWaiting] = the request reached the PC.
     */
    suspend fun pairByAsking(pc: PcFound, device: String, onWaiting: () -> Unit = {},
                             pollMs: Long = 2_000L): Result<String> = runCatching {
        val base = "http://${pc.host}:${pc.port}"
        val id = api.pairRequest(base, device)
        onWaiting()
        val until = now() + 185_000L
        var link: String? = null
        while (link == null) {
            val st = api.pairState(base, id)
            when (st.state) {
                "ok" -> link = st.link ?: throw PcLinkException("The PC said yes but sent no link - try again.")
                "denied" -> throw PcLinkException("The PC said no (Don't allow).")
                "expired" -> throw PcLinkException("Nobody answered on the PC in time - try again.")
            }
            if (link == null) {
                if (now() > until) throw PcLinkException("Nobody answered on the PC in time - try again.")
                kotlinx.coroutines.delay(pollMs)
            }
        }
        val cfg = PcLinkConfig.parse(link) ?: throw PcLinkException("The PC sent a link this app doesn't understand.")
        // the address that answered goes first: the PC's own list may start with another network
        val ordered = cfg.copy(hosts = (listOf(pc.host) + cfg.hosts).distinct())
        pair(ordered).getOrThrow()
    }

    /** The PC's AniList sign-in (a TV has no browser to sign in): the token, or null. */
    suspend fun anilistToken(): String? = withPc { b, t -> api.anilistToken(b, t) }

    suspend fun sendLink(link: String): String = withPc { b, t -> api.sendLink(b, t, link) }

    suspend fun cleanList(): PcCleanList = withPc { b, t -> api.cleanList(b, t) }

    suspend fun clean(ids: List<String>, onlyCopies: Boolean, forever: Boolean): PcCleanResult =
        withPc { b, t -> api.clean(b, t, ids, onlyCopies, forever) }

    suspend fun unlink() {
        store.save(null)
        store.setRequested(emptyList())
        _state.value = PcLinkState()
    }

    /** Tries the last working address first, then all the others at once; first to answer wins. */
    private suspend fun findHost(config: PcLinkConfig, preferred: String?): Result<Pair<String, String>> {
        var lastError: Exception? = null
        if (preferred != null && preferred in config.hosts) {
            try {
                return Result.success(preferred to api.hello(config.baseUrl(preferred), config.token))
            } catch (e: PcLinkException) {
                if (e.unauthorized) return Result.failure(e)
                lastError = e
            } catch (e: Exception) {
                lastError = e
            }
        }
        val others = config.hosts.filter { it != preferred }
        if (others.isEmpty()) return Result.failure(lastError ?: PcLinkException("No PC address"))
        return coroutineScope {
            val tries = others.map { h ->
                async {
                    try { Result.success(h to api.hello(config.baseUrl(h), config.token)) }
                    catch (e: Exception) { Result.failure<Pair<String, String>>(e) }
                }
            }
            val pending = tries.toMutableList()
            var failure: Throwable? = lastError
            while (pending.isNotEmpty()) {
                val (d, r) = select { pending.forEach { d -> d.onAwait { d to it } } }
                pending.remove(d)
                if (r.isSuccess) {
                    pending.forEach { it.cancel() }
                    return@coroutineScope r
                }
                val e = r.exceptionOrNull()
                if (failure == null || (e is PcLinkException && e.unauthorized)) failure = e
            }
            Result.failure(failure ?: PcLinkException("PC not reachable"))
        }
    }

    private suspend fun <T> withPc(block: suspend (base: String, token: String) -> T): T {
        val cfg = store.currentConfig() ?: throw PcLinkException("Not linked to a PC")
        val preferred = _state.value.host ?: store.lastHost()
        if (preferred != null && preferred in cfg.hosts) {
            try {
                return block(cfg.baseUrl(preferred), cfg.token).also {
                    if (_state.value.host != preferred) _state.update { s -> s.copy(host = preferred) }
                }
            } catch (e: PcLinkException) {
                if (e.unauthorized) throw e
            } catch (e: java.io.IOException) {
                // address changed (left home): look again below
            }
        }
        val (host, _) = findHost(cfg, null).getOrElse { err ->
            if (err is PcLinkException && err.unauthorized) throw err
            // none of the saved addresses answers: the PC may have a new address on this network (Wi-Fi instead of
            // a cable, the router gave it another one) - look for it here and keep the new address
            val moved = rediscover(cfg) ?: throw unreachable(err, cfg)
            moved to cfg.name
        }
        store.setLastHost(host)
        _state.update { it.copy(host = host) }
        val now = store.currentConfig() ?: cfg
        return block(now.baseUrl(host), now.token)
    }

    /** This device's home-network prefixes ("192.168.1."); set by the app (needs Android's network service). */
    var localPrefixes: () -> List<String> = { emptyList() }
    private var lastRediscover = 0L

    /**
     * The linked PC at a new address on this network: every Video Capture found here is asked with the saved code;
     * the one that answers is our PC - its address is put first in the saved link. At most once a minute.
     */
    internal suspend fun rediscover(cfg: PcLinkConfig): String? {
        if (now() - lastRediscover < 60_000L) return null
        lastRediscover = now()
        val prefixes = localPrefixes()
        if (prefixes.isEmpty()) return null
        for (f in discover(prefixes, cfg.port).filter { it.host !in cfg.hosts }) {
            val ok = runCatching { api.hello(cfg.baseUrl(f.host), cfg.token) }.isSuccess
            if (ok) {
                // keep the newest home addresses first and the Tailscale ones; at most 6
                val hosts = (listOf(f.host) + cfg.hosts).distinct().let { hs ->
                    (hs.filterNot { PcLinkConfig.isTailscale(it) }.take(4) + hs.filter { PcLinkConfig.isTailscale(it) })
                }
                store.save(cfg.copy(hosts = hosts))
                store.setLastHost(f.host)
                return f.host
            }
        }
        return null
    }

    private fun unreachable(e: Throwable, cfg: PcLinkConfig): Throwable =
        if (e is PcLinkException && e.unauthorized) e else PcLinkException(
            "Can't reach ${cfg.name}. Is the PC on with Video Capture running" +
                (if (cfg.hosts.any { PcLinkConfig.isTailscale(it) }) " (and Tailscale on, when away from home)?"
                 else "? Away from home you need Tailscale - see Settings.")
        )

    /** Asks the PC what's downloaded / in progress. Returns false when it can't be reached. */
    suspend fun refresh(withStatus: Boolean = false): Boolean = mutex.withLock {
        if (store.currentConfig() == null) return false
        _state.update { it.copy(checking = true) }
        return try {
            sendQueued()
            runCatching { sendQueuedPositions() }
            val d = withPc { base, token -> api.downloaded(base, token) }
            val status = if (withStatus) runCatching { withPc { b, t -> api.status(b, t) } }.getOrNull() else null
            val finished = settleRequests(d)
            val req = store.requested()
            _state.update {
                it.copy(connected = true, checking = false, error = null, downloaded = d.shows, play4k = d.play4k,
                    busy = d.busy.associateBy { b -> b.aniListId to b.episode },
                    requested = req.map { r -> r.aniListId to r.episode }.toSet(),
                    status = status ?: it.status, updatedAt = now())
            }
            if (finished.isNotEmpty()) onFinished(finished)
            onPending(req.isNotEmpty())
            true
        } catch (e: Exception) {
            _state.update { it.copy(connected = false, checking = false, error = e.message ?: "PC not reachable") }
            false
        }
    }

    /** Requests made while the PC was off / asleep: sent now that it answers (one call per show). */
    private suspend fun sendQueued() {
        val queued = store.requested().filter { !it.sent }
        if (queued.isEmpty()) return
        for ((id, list) in queued.groupBy { it.aniListId }) {
            val season = list.any { it.episode == 0 }
            val eps = list.map { it.episode }.filter { it > 0 }.distinct().sorted()
            val r = withPc { b, t -> api.download(b, t, id, eps, season, list.first().title) }
            val wanted = if (r.ok) (r.asked + r.waiting).distinct() else emptyList()
            val rest = store.requested().filter { !(it.aniListId == id && !it.sent) }
            val first = list.minOf { it.at }
            store.setRequested(rest + wanted.filter { ep -> rest.none { it.aniListId == id && it.episode == ep } }
                .map { Requested(id, it, list.first().title, first) })
        }
    }

    /** Drops asked-for episodes that are on the PC now (returned, to notify) or were asked > 3 days ago. */
    internal suspend fun settleRequests(d: PcDownloaded): List<Requested> {
        val req = store.requested()
        if (req.isEmpty()) return emptyList()
        val done = req.filter { d.shows[it.aniListId]?.containsKey(it.episode) == true }
        val busy = d.busy.map { it.aniListId to it.episode }.toSet()
        // sent: forgotten 3 days after asking (unless the PC still works on it); unsent: kept 2 weeks
        val keep = req.filter {
            it !in done && (!it.sent && now() - it.at < 14 * 86_400_000L ||
                now() - it.at < 3 * 86_400_000L || (it.aniListId to it.episode) in busy)
        }
        if (keep.size != req.size) store.setRequested(keep)
        return done
    }

    /** "Download on PC": one episode, several, or the whole season (the PC skips what it has / isn't out). */
    suspend fun requestDownload(aniListId: Int, title: String, episodes: List<Int>, season: Boolean = false):
        Result<PcDownloadResult> = runCatching {
        val r = try {
            withPc { b, t -> api.download(b, t, aniListId, episodes, season, title) }
        } catch (e: PcLinkException) {
            if (e.unauthorized || store.currentConfig() == null) throw e
            return@runCatching queue(aniListId, title, episodes, season)
        } catch (e: java.io.IOException) {
            if (store.currentConfig() == null) throw e
            return@runCatching queue(aniListId, title, episodes, season)
        }
        if (!r.ok) throw PcLinkException(r.message.ifBlank { "The PC couldn't add it" })
        val wanted = (r.asked + r.waiting).distinct()
        if (wanted.isNotEmpty()) {
            val old = store.requested()
            val add = wanted.filter { ep -> old.none { it.aniListId == aniListId && it.episode == ep } }
                .map { Requested(aniListId, it, title, now()) }
            store.setRequested(old + add)
        }
        refresh()
        r
    }

    /** The PC is off / asleep / away: keep the request and send it when the PC answers. */
    private suspend fun queue(aniListId: Int, title: String, episodes: List<Int>, season: Boolean): PcDownloadResult {
        val old = store.requested()
        val eps = (if (season) listOf(0) else emptyList()) + episodes
        val add = eps.distinct().filter { ep -> old.none { it.aniListId == aniListId && it.episode == ep } }
            .map { Requested(aniListId, it, title, now(), sent = false) }
        val all = old + add
        store.setRequested(all)
        _state.update { it.copy(requested = all.map { r -> r.aniListId to r.episode }.toSet()) }
        onPending(true)
        val what = if (season) "The whole season" else if (episodes.size == 1) "Episode ${episodes[0]}" else
            "${episodes.size} episodes"
        return PcDownloadResult(true, emptyList(), emptyList(), episodes, emptyList(),
            "The PC isn't reachable now (off or asleep?). $what will be sent to it as soon as it's on.", queued = true)
    }

    /** Where the episode was stopped on the PC (its player, VLC & co., or this phone earlier); null = no answer. */
    suspend fun position(aniListId: Int, episode: Int): PcPosition? =
        runCatching { withPc { b, t -> api.position(b, t, aniListId, episode) } }.getOrNull()

    /**
     * Tell the PC where the phone's player is ([final] = stopped, the PC saves it). Not reachable (no PC / away
     * without Tailscale): kept and sent with its own time as soon as the PC answers - nothing watched is lost.
     */
    fun sendPosition(aniListId: Int, episode: Int, posMs: Long, durMs: Long, final: Boolean, who: String = "") {
        val q = QueuedPosition(aniListId, episode, posMs / 1000.0, durMs / 1000.0, final, now(), who)
        scope.launch {
            val ok = runCatching {
                withPc { b, t -> api.setPosition(b, t, aniListId, episode, q.posSec, q.durSec, final, who) }
            }.isSuccess
            if (!ok) queuePosition(q)
        }
    }

    private val positionsLock = Mutex()

    internal suspend fun queuePosition(q: QueuedPosition) = positionsLock.withLock {
        val rest = store.queuedPositions().filterNot { it.aniListId == q.aniListId && it.episode == q.episode }
        store.setQueuedPositions((rest + q).sortedBy { it.at }.takeLast(200))
    }

    /** Positions from while the PC was away, oldest first; each forgotten once the PC has it. */
    private suspend fun sendQueuedPositions() = positionsLock.withLock {
        for (q in store.queuedPositions().sortedBy { it.at }) {
            withPc { b, t -> api.setPosition(b, t, q.aniListId, q.episode, q.posSec, q.durSec, q.final, q.who, q.at) }
            store.setQueuedPositions(store.queuedPositions().filterNot { it == q })
        }
    }

    /** The household's names for "Who's watching?" (from the PC; the last ones known when it's away). */
    suspend fun profiles(): List<String> {
        val fresh = runCatching { withPc { b, t -> api.profiles(b, t) } }.getOrNull()
        if (!fresh.isNullOrEmpty()) store.setProfiles(fresh)
        return fresh?.takeIf { it.isNotEmpty() } ?: store.profiles()
    }

    suspend fun watcher(): String = store.watcher()
    suspend fun setWatcher(who: String) = store.setWatcher(who)

    /** The exact aniplus page from the PC (null = PC not reachable: use the phone's own guess). */
    suspend fun link(aniListId: Int, episode: Int): PcEpisodeLink? =
        runCatching { withPc { b, t -> api.link(b, t, aniListId, episode) } }.getOrNull()

    suspend fun intro(aniListId: Int, episode: Int, lengthSec: Double): List<PcSegment> =
        runCatching { withPc { b, t -> api.intro(b, t, aniListId, episode, lengthSec) } }.getOrDefault(emptyList())

    /** This phone screen's best refresh rate: the PC sends its smooth 4K 144 copy to 100 Hz+ screens. */
    var screenHz: Float = 0f
    /** This device decodes 4K HEVC (the PC's 4K copies) / at 144 fps (the smooth one); most TVs: 4K only to 60. */
    var decodes4k: Boolean = true
    var decodes4k144: Boolean = true

    /**
     * Address for playing an episode from the PC (send the code as `Authorization: Bearer`). The PC sends
     * the episode's 4K copy when it has one; [original] = the episode's own file (e.g. the 4K one won't decode).
     */
    fun fileUrl(aniListId: Int, episode: Int, original: Boolean = false, copy: String? = null): String? {
        val s = _state.value
        val cfg = s.config ?: return null
        val host = s.host ?: cfg.hosts.firstOrNull() ?: return null
        // the version is picked here when the episode's copies are known (so the player can show / change it)
        val pick = copy ?: if (original) null else pickVersion(aniListId, episode)
        return "${cfg.baseUrl(host)}/api/file/$aniListId/$episode?hz=${screenHz.toInt()}" +
            (if (!decodes4k144) "&smooth=0" else "") + (if (original || !decodes4k) "&original=1" else "") +
            (if (pick != null) "&copy=$pick" else "")
    }

    /** The versions of an episode this device can play: "original" first, then the PC's 4K copies it decodes. */
    fun versions(aniListId: Int, episode: Int): List<String> {
        val f = _state.value.downloaded[aniListId]?.get(episode) ?: return listOf("original")
        val ok = f.copies.keys.filter { decodes4k && (!it.startsWith("smooth") || decodes4k144) }
        return listOf("original") + listOf("smooth_best", "smooth", "best", "fast").filter { it in ok }
    }

    /**
     * The version to play: like the PC's player - a 100 Hz+ screen that decodes 4K at 144 fps gets the smooth 4K 144
     * copy, else Best, then Fast; "original" when there is no copy or the PC's setting is off. null = not known yet.
     */
    fun pickVersion(aniListId: Int, episode: Int): String? {
        val s = _state.value
        val f = s.downloaded[aniListId]?.get(episode) ?: return null
        if (!s.play4k || !decodes4k) return "original"
        val ok = versions(aniListId, episode)
        val order = if (screenHz >= 100 && decodes4k144) listOf("smooth_best", "smooth", "best", "fast")
            else listOf("best", "fast", "smooth_best", "smooth")
        return order.firstOrNull { it in ok } ?: "original".also { f.size }
    }

    fun token(): String? = _state.value.config?.token

    /** While the app is open: every minute, every 15 s while something asked for is pending. */
    fun startPolling() {
        if (poller?.isActive == true) return
        poller = scope.launch {
            while (isActive) {
                if (store.currentConfig() != null) refresh(withStatus = true)
                val s = _state.value
                delay(if (s.requested.isNotEmpty() || s.busy.isNotEmpty()) 15_000L else 60_000L)
            }
        }
    }

    fun stopPolling() {
        poller?.cancel()
        poller = null
    }
}
