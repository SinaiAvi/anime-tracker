package com.example.animetracker.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import com.example.BuildConfig
import com.example.animetracker.AnimeTrackerApp
import com.example.animetracker.data.franchise.FranchiseItem
import com.example.animetracker.data.franchise.FranchiseNode
import com.example.animetracker.data.franchise.FranchiseResolver
import com.example.animetracker.data.notify.BackgroundChecks
import com.example.animetracker.data.pclink.PcFound
import com.example.animetracker.data.pclink.PcLinkConfig
import com.example.animetracker.data.pclink.PcLinkState
import com.example.animetracker.player.PcPlayerActivity
import com.example.animetracker.data.repository.AnimeRepository
import com.example.animetracker.data.sync.AniListAccount
import com.example.animetracker.data.sync.AuthStore
import com.example.animetracker.data.sync.SyncState
import com.example.animetracker.data.watch.AniPlusWatchProvider
import com.example.animetracker.data.watch.WatchSearchResult
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.SeasonGroup
import com.example.animetracker.domain.model.WatchStatus
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AnimeViewModel(application: Application) : AndroidViewModel(application) {
    /** Background work here never closes the app: errors are logged (CrashLog) and shown as a short message. */
    private val guard = com.example.animetracker.CrashLog.guard(application, "AnimeViewModel") { _userMessage.value = it }


    private val container = (application as AnimeTrackerApp).container
    private val repository: AnimeRepository = container.repository
    private val syncManager = container.syncManager
    private val authStore = container.authStore
    private val watchProvider = AniPlusWatchProvider()

    // ---------------- AniList account & sync ----------------

    val account: StateFlow<AniListAccount?> = authStore.account
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val lastSyncAt: StateFlow<Long> = authStore.lastSyncAt
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    val syncState: StateFlow<SyncState> = syncManager.state

    /** One-off messages for a toast/snackbar (sign-in result etc.). */
    private val _userMessage = MutableStateFlow<String?>(null)
    val userMessage: StateFlow<String?> = _userMessage.asStateFlow()

    fun consumeUserMessage() {
        _userMessage.value = null
    }

    /** AniList sign-in page, or null when no AniList client id is configured in .env. */
    fun signInUrl(): String? {
        val clientId = BuildConfig.ANILIST_CLIENT_ID.trim()
        if (clientId.isEmpty() || clientId == "0" || clientId.any { !it.isDigit() }) return null
        return AuthStore.authorizeUrl(clientId)
    }

    /** Handles animetracker://anilist-auth#access_token=... ; returns true if it was a sign-in redirect. */
    fun handleAuthRedirect(uri: Uri?): Boolean {
        val token = AuthStore.tokenFromRedirect(uri) ?: return false
        viewModelScope.launch(guard) {
            syncManager.signIn(token)
                .onSuccess { _userMessage.value = "Signed in as ${it.name}. Your list is syncing." }
                .onFailure { _userMessage.value = "Sign-in failed: ${it.message ?: "unknown error"}" }
        }
        return true
    }

    fun syncNow() {
        syncManager.syncInBackground()
    }

    /** Called when the app comes to the foreground: picks up changes made on other devices. */
    fun onAppResumed() {
        if (account.value != null && System.currentTimeMillis() - lastSyncAt.value > 2 * 60_000) {
            syncManager.syncInBackground()
        }
        pcLink.startPolling()
        viewModelScope.launch(guard) { runCatching { BackgroundChecks.checkAiring(getApplication()) } }
    }

    fun onAppPaused() {
        pcLink.stopPolling()
    }

    // ---------------- PC link (Video Capture on the PC is this phone's server) ----------------

    private val pcLink = container.pcLink
    private val pcLinkStore = container.pcLinkStore

    val pcState: StateFlow<PcLinkState> = pcLink.state

    // ---- Clean space on the PC
    private val _cleanList = MutableStateFlow<com.example.animetracker.data.pclink.PcCleanList?>(null)
    val cleanList: StateFlow<com.example.animetracker.data.pclink.PcCleanList?> = _cleanList
    private val _cleanBusy = MutableStateFlow(false)
    val cleanBusy: StateFlow<Boolean> = _cleanBusy
    private val _cleanNote = MutableStateFlow<String?>(null)
    val cleanNote: StateFlow<String?> = _cleanNote

    fun loadClean() = cleanJob {
        _cleanNote.value = null
        _cleanList.value = pcLink.cleanList()
    }

    fun cleanPc(ids: List<String>, onlyCopies: Boolean, forever: Boolean) = cleanJob {
        val r = pcLink.clean(ids, onlyCopies, forever)
        _cleanNote.value = "Deleted ${r.deleted} · ${com.example.animetracker.data.pclink.PcClean.gb(r.freed)}" +
            (if (r.failed.isEmpty()) "" else "\nNot deleted: " + r.failed.take(3).joinToString("; "))
        _cleanList.value = pcLink.cleanList()
        pcLink.refresh()
    }

    private fun cleanJob(work: suspend () -> Unit) {
        if (_cleanBusy.value) return
        _cleanBusy.value = true
        viewModelScope.launch {
            try { work() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                _cleanNote.value = if (e.message == "not found") "Update Video Capture on the PC first."
                    else e.message ?: "The PC didn't answer."
            } finally { _cleanBusy.value = false }
        }
    }

    val notifyDownloads: StateFlow<Boolean> = pcLinkStore.notifyDownloads
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val notifyEpisodes: StateFlow<Boolean> = pcLinkStore.notifyEpisodes
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val _pcBusy = MutableStateFlow(false)
    /** Pairing / asking the PC right now (buttons show progress). */
    val pcBusy: StateFlow<Boolean> = _pcBusy.asStateFlow()

    /** animetracker://pc-link?... from the PC's QR code (phone camera or in-app scanner). */
    fun handlePcLinkUri(uri: Uri?): Boolean {
        if (uri?.scheme != PcLinkConfig.SCHEME || uri.host != PcLinkConfig.HOST) return false
        val cfg = PcLinkConfig.parse(uri.toString())
        if (cfg == null) {
            _userMessage.value = "That QR code isn't a complete PC link - show it again in the PC's Settings → Phone."
            return true
        }
        pairPc(cfg)
        return true
    }

    /** A torrent link (typed here, or a magnet tapped in the phone's browser): the PC downloads it. */
    fun sendLinkToPc(link: String) {
        if (link.isBlank()) return
        _userMessage.value = "Sent to the PC - it's checking the link…"
        viewModelScope.launch(guard) {
            _userMessage.value = try { pcLink.sendLink(link.trim()) } catch (e: com.example.animetracker.data.pclink.PcLinkException) {
                if (e.message == "not found") "Update Video Capture on the PC first." else e.message
            } catch (e: java.io.IOException) { "The PC didn't answer." }
        }
    }

    fun handleMagnet(uri: Uri?): Boolean {
        if (uri?.scheme != "magnet") return false
        sendLinkToPc(uri.toString())
        return true
    }

    fun pairPcFromText(text: String?) {
        val cfg = PcLinkConfig.parse(text)
        if (cfg == null) {
            _userMessage.value = "That isn't the PC's code. In Video Capture open Settings → Phone and scan the QR code there."
            return
        }
        pairPc(cfg)
    }

    fun pairPc(cfg: PcLinkConfig) {
        viewModelScope.launch(guard) {
            _pcBusy.value = true
            pcLink.pair(cfg)
                .onSuccess { _userMessage.value = "Linked to $it. Episodes on the PC now show ⬇." }
                .onFailure {
                    _userMessage.value = if (it is com.example.animetracker.data.pclink.PcLinkException && it.unauthorized)
                        it.message else "Saved, but the PC didn't answer from here: ${it.message}"
                }
            _pcBusy.value = false
        }
    }

    // ---------------- TV: no camera / browser -> find the PC on the network, "Allow" on the PC, AniList from it

    data class PcFind(val searching: Boolean = false, val found: List<PcFound>? = null, val asking: PcFound? = null)

    private val _pcFind = MutableStateFlow(PcFind())
    val pcFind: StateFlow<PcFind> = _pcFind.asStateFlow()

    /** Running on a TV (Android TV / Google TV): no QR scanner, no browser sign-in. */
    val isTv: Boolean = com.example.animetracker.ui.Tv.isTv(getApplication())

    private fun localPrefixes(): List<String> = (getApplication<Application>() as AnimeTrackerApp).localPrefixes()

    fun findPcs() {
        if (_pcFind.value.searching) return
        viewModelScope.launch(guard) {
            _pcFind.value = PcFind(searching = true)
            val prefixes = localPrefixes()
            // debug builds: `adb shell setprop debug.animetracker.pcport <port>` = a test PC on another port
            val port = if (BuildConfig.DEBUG) runCatching {
                Runtime.getRuntime().exec(arrayOf("getprop", "debug.animetracker.pcport")).inputStream
                    .bufferedReader().readText().trim().toIntOrNull()
            }.getOrNull() ?: PcLinkConfig.DEFAULT_PORT else PcLinkConfig.DEFAULT_PORT
            val found = if (prefixes.isEmpty()) emptyList() else pcLink.discover(prefixes, port)
            _pcFind.value = PcFind(found = found)
            if (prefixes.isEmpty()) _userMessage.value = "Not on a home network (Wi-Fi or cable) - can't look for the PC."
            else if (found.isEmpty()) _userMessage.value = "No PC found on ${prefixes.joinToString { it + "x" }}. " +
                "On the PC: Video Capture → Settings → Phone → switch it on, then search again."
        }
    }

    private fun deviceName(): String {
        val ctx = getApplication<Application>()
        val name = runCatching {
            android.provider.Settings.Global.getString(ctx.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
        }.getOrNull()
        return name?.takeIf { it.isNotBlank() } ?: (android.os.Build.MODEL + if (isTv) " (TV)" else "")
    }

    /** Links to [pc] by asking it: the PC shows "Allow?"; then, if this device isn't signed in, AniList from the PC. */
    fun pairByAsking(pc: PcFound) {
        if (_pcBusy.value) return
        viewModelScope.launch(guard) {
            _pcFind.value = _pcFind.value.copy(asking = pc)
            _pcBusy.value = true
            pcLink.pairByAsking(pc, deviceName(), onWaiting = {
                _userMessage.value = "Now click Allow on the PC (${pc.name})."
            }).onSuccess {
                _userMessage.value = "Linked to $it. Episodes on the PC now show ⬇."
                _pcFind.value = PcFind()
                if (account.value == null) signInFromPc(quiet = true)
            }.onFailure {
                _userMessage.value = it.message ?: "Couldn't link to the PC."
                _pcFind.value = _pcFind.value.copy(asking = null)
            }
            _pcBusy.value = false
        }
    }

    /** Sign in with the AniList account the linked PC uses (TVs have no browser for the sign-in page). */
    fun signInFromPc(quiet: Boolean = false) {
        viewModelScope.launch(guard) {
            val token = runCatching { pcLink.anilistToken() }.getOrNull()
            if (token == null) {
                if (!quiet || !isTv) _userMessage.value = "The PC isn't signed in to AniList (or didn't answer). " +
                    "Sign in on the PC first: Video Capture → Library → Sign in."
                else _userMessage.value = "Linked. The PC isn't signed in to AniList - sign in there, then use " +
                    "\"Sign in with the PC's account\"."
                return@launch
            }
            syncManager.signIn(token)
                .onSuccess { _userMessage.value = "Signed in as ${it.name} (from the PC). Your list is syncing." }
                .onFailure { _userMessage.value = "Sign-in failed: ${it.message ?: "unknown error"}" }
        }
    }

    fun unlinkPc() {
        viewModelScope.launch(guard) {
            pcLink.unlink()
            _userMessage.value = "This phone is no longer linked to the PC."
        }
    }

    fun refreshPc() {
        viewModelScope.launch(guard) {
            _pcBusy.value = true
            pcLink.refresh(withStatus = true)
            _pcBusy.value = false
        }
    }

    /** "Download on PC": [episodes] of [anime], or its whole season. */
    fun downloadOnPc(anime: Anime, episodes: List<Int>, season: Boolean = false) {
        viewModelScope.launch(guard) {
            _pcBusy.value = true
            pcLink.requestDownload(anime.aniListId, anime.displayTitle, episodes, season)
                .onSuccess { _userMessage.value = it.message + if (it.asked.isNotEmpty() || it.queued) " You'll get a notification when it's ready." else "" }
                .onFailure { _userMessage.value = it.message ?: "The PC didn't answer." }
            _pcBusy.value = false
        }
    }

    /**
     * "Watch on aniplus": the exact episode page from the PC (it knows aniplus's real episode ids); when the PC
     * can't be reached, the phone's own guess (saved episode link / show link / aniplus search).
     */
    fun watchOnAniplus(context: android.content.Context, anime: Anime, episode: Int) {
        viewModelScope.launch(guard) {
            _pcBusy.value = true
            val link = if (pcState.value.linked) kotlinx.coroutines.withTimeoutOrNull(22_000L) {
                pcLink.link(anime.aniListId, episode)
            } else null
            _pcBusy.value = false
            if (link != null && link.url.isEmpty()) {
                _userMessage.value = link.message.ifBlank { "Episode $episode isn't out yet." }
                return@launch
            }
            val url = link?.url?.takeIf { it.isNotBlank() }
                ?: anime.episodeUrl ?: anime.watchUrl
                ?: "https://aniplus.co/animePage?q=" + Uri.encode(anime.titleRomaji)
            if (link != null && !link.exact) _userMessage.value = "No exact page for this episode yet - opened the " +
                "aniplus search. Open the show on aniplus once on the PC and it's exact from then on."
            try {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                _userMessage.value = "No browser to open $url"
            }
        }
    }

    // ---------------- Save to phone (offline) ----------------
    private val offline = container.offline
    val offlineSaved = offline.saved
    val offlineCopying = offline.copying
    val offlineError = offline.lastError

    fun saveToPhone(context: android.content.Context, anime: Anime, episodes: List<Int>) {
        val files = pcState.value.downloaded[anime.aniListId].orEmpty()
        val eps = episodes.filter { it in files && offline.file(anime.aniListId, it) == null }
        if (eps.isEmpty()) {
            _userMessage.value = "Nothing to save - already on the phone, or not on the PC."
            return
        }
        for (ep in eps) com.example.animetracker.data.offline.OfflineStore.save(context, anime.aniListId, ep,
            anime.displayTitle, com.example.animetracker.data.offline.OfflineStore.ext(files[ep]?.name))
        _userMessage.value = "Saving ${if (eps.size == 1) "episode ${eps[0]}" else "${eps.size} episodes"} to the " +
            "phone - see the notification."
    }

    fun deleteFromPhone(context: android.content.Context, anime: Anime, episode: Int) {
        com.example.animetracker.data.offline.OfflineStore.cancel(context, anime.aniListId, episode)
        offline.delete(anime.aniListId, episode)
    }

    fun deleteAllFromPhone() {
        offline.deleteAll()
        _userMessage.value = "Deleted the saved episodes from the phone."
    }

    fun offlineUsedBytes(): Long = offline.usedBytes()

    /** Intent for "Play from PC" (the phone's own copy when saved), or null (with a message). */
    fun pcPlayIntent(context: android.content.Context, anime: Anime, episode: Int): android.content.Intent? {
        offline.file(anime.aniListId, episode)?.let { f ->
            return PcPlayerActivity.intent(context, Uri.fromFile(f).toString(), pcLink.token() ?: "-",
                anime.aniListId, episode, anime.displayTitle)
        }
        val url = pcLink.fileUrl(anime.aniListId, episode)
        val token = pcLink.token()
        if (url == null || token == null) {
            _userMessage.value = "Link the PC first (Settings → PC link)."
            return null
        }
        return PcPlayerActivity.intent(context, url, token, anime.aniListId, episode, anime.displayTitle)
    }

    fun setNotifyDownloads(on: Boolean) {
        viewModelScope.launch(guard) { pcLinkStore.setNotifyDownloads(on) }
    }

    fun setNotifyEpisodes(on: Boolean) {
        viewModelScope.launch(guard) { pcLinkStore.setNotifyEpisodes(on) }
    }

    suspend fun shouldAskNotificationPermission(): Boolean = !pcLinkStore.askedNotificationPermission()

    fun notificationPermissionAsked() {
        viewModelScope.launch(guard) { pcLinkStore.setAskedNotificationPermission() }
    }

    fun signOut() {
        viewModelScope.launch(guard) {
            syncManager.signOut()
            _userMessage.value = "Signed out. Your list stays on this phone."
        }
    }

    // ---------------- Quick "shows I already watched" entry ----------------

    private val _historyQuery = MutableStateFlow("")
    val historyQuery: StateFlow<String> = _historyQuery.asStateFlow()

    private val _historyResults = MutableStateFlow<List<Anime>>(emptyList())
    val historyResults: StateFlow<List<Anime>> = _historyResults.asStateFlow()

    private val _isHistoryLoading = MutableStateFlow(false)
    val isHistoryLoading: StateFlow<Boolean> = _isHistoryLoading.asStateFlow()

    private val _historyError = MutableStateFlow<String?>(null)
    val historyError: StateFlow<String?> = _historyError.asStateFlow()

    fun setHistoryQuery(query: String) {
        _historyQuery.value = query
    }

    @OptIn(FlowPreview::class)
    private fun observeHistoryQuery() {
        viewModelScope.launch(guard) {
            _historyQuery
                .debounce(350)
                .distinctUntilChanged()
                .collectLatest { query ->
                    _historyError.value = null
                    if (query.isBlank()) {
                        _historyResults.value = emptyList()
                        return@collectLatest
                    }
                    _isHistoryLoading.value = true
                    try {
                        _historyResults.value = repository.searchAniList(query)
                    } catch (e: Exception) {
                        _historyError.value = e.message ?: "Search failed"
                    } finally {
                        _isHistoryLoading.value = false
                    }
                }
        }
    }

    /**
     * Sets progress directly ("I watched up to episode N"). Without an explicit [status]:
     * all episodes -> Completed, some -> Watching (or keeps Paused/Dropped), none -> keeps the status.
     */
    fun setProgress(anime: Anime, watched: Int, status: WatchStatus? = null) {
        viewModelScope.launch(guard) {
            val updated = repository.updateUserState(anime, prune = true) { current ->
                val total = current.episodes
                val count = watched.coerceIn(0, total ?: Int.MAX_VALUE)
                val newStatus = status ?: when {
                    total != null && count >= total -> WatchStatus.COMPLETED
                    count > 0 -> current.watchStatus
                        ?.takeIf { it == WatchStatus.PAUSED || it == WatchStatus.DROPPED || it == WatchStatus.WATCHING }
                        ?: WatchStatus.WATCHING
                    else -> current.watchStatus
                }
                current.copy(watchedEpisodes = count, watchStatus = newStatus)
            }
            refreshSelected(anime.aniListId, updated)
        }
    }

    /** Removes the anime from the list (and from AniList on the next sync). */
    fun removeFromList(anime: Anime) {
        viewModelScope.launch(guard) {
            val updated = repository.updateUserState(anime, prune = true) {
                it.copy(watchedEpisodes = 0, watchStatus = null)
            }
            refreshSelected(anime.aniListId, updated)
        }
    }

    /** "I finished this": all episodes watched (when the count is known) and Completed. */
    fun markCompleted(anime: Anime) {
        val total = anime.episodes
        if (total != null) {
            setProgress(anime, total, WatchStatus.COMPLETED)
        } else {
            updateStatus(anime, WatchStatus.COMPLETED)
        }
    }

    // Screen states
    private val _trendingAnime = MutableStateFlow<List<Anime>>(emptyList())
    val trendingAnime: StateFlow<List<Anime>> = _trendingAnime.asStateFlow()

    private val _isTrendingLoading = MutableStateFlow(false)
    val isTrendingLoading: StateFlow<Boolean> = _isTrendingLoading.asStateFlow()

    private val _trendingError = MutableStateFlow<String?>(null)
    val trendingError: StateFlow<String?> = _trendingError.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Anime>>(emptyList())
    val searchResults: StateFlow<List<Anime>> = _searchResults.asStateFlow()

    private val _isSearchLoading = MutableStateFlow(false)
    val isSearchLoading: StateFlow<Boolean> = _isSearchLoading.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    // Local My List Search Query
    private val _myListSearchQuery = MutableStateFlow("")
    val myListSearchQuery: StateFlow<String> = _myListSearchQuery.asStateFlow()

    private val _myListStatusFilter = MutableStateFlow<WatchStatus?>(null)
    val myListStatusFilter: StateFlow<WatchStatus?> = _myListStatusFilter.asStateFlow()

    /** My List groups that are OPEN (empty = every group starts closed: quick to move through, esp. on a TV). */
    private val _expandedGroupIds = MutableStateFlow<Set<String>>(emptySet())
    val expandedGroupIds: StateFlow<Set<String>> = _expandedGroupIds.asStateFlow()

    private val _detailsError = MutableStateFlow<String?>(null)
    val detailsError: StateFlow<String?> = _detailsError.asStateFlow()

    // Details state
    private val _selectedAnime = MutableStateFlow<Anime?>(null)
    val selectedAnime: StateFlow<Anime?> = _selectedAnime.asStateFlow()

    private val _sisterSeasons = MutableStateFlow<List<Anime>>(emptyList())
    val sisterSeasons: StateFlow<List<Anime>> = _sisterSeasons.asStateFlow()

    private val _isDetailsLoading = MutableStateFlow(false)
    val isDetailsLoading: StateFlow<Boolean> = _isDetailsLoading.asStateFlow()

    private val _potentialWatchLink = MutableStateFlow<WatchSearchResult?>(null)
    val potentialWatchLink: StateFlow<WatchSearchResult?> = _potentialWatchLink.asStateFlow()

    init {
        loadTrending()
        observeSearchQuery()
        observeHistoryQuery()
        // Pick up the list from AniList (and upload anything pending) when the app starts.
        syncManager.syncInBackground()
        observeFranchises()
    }

    /** Whenever the set of shows on the list changes, load AniList relation data for grouping. */
    @OptIn(FlowPreview::class)
    private fun observeFranchises() {
        viewModelScope.launch(guard) {
            repository.getSavedAnimeFlow()
                .map { list -> list.filter { it.isTracked }.map { it.aniListId }.toSet() }
                .distinctUntilChanged()
                .debounce(1500)
                .collectLatest { ids -> runCatching { repository.refreshFranchises(ids) } }
        }
    }

    // My List grouped reactive State (filtered dynamic result with Status and Search Support)
    val savedGroupedAnime: StateFlow<List<SeasonGroup>> = combine(
        combine(repository.getSavedAnimeFlow(), repository.franchiseNodesFlow()) { list, nodes ->
            groupByFranchise(list, nodes)
        },
        _myListSearchQuery,
        _myListStatusFilter
    ) { groups, query, statusFilter ->
        var result = groups
        
        // 1. Filter by Status if active
        if (statusFilter != null) {
            result = result.mapNotNull { group ->
                val matchingSeasons = group.seasons.filter { it.watchStatus == statusFilter }
                if (matchingSeasons.isNotEmpty()) {
                    group.copy(seasons = matchingSeasons)
                } else {
                    null
                }
            }
        }
        
        // 2. Filter by Search Query matching group title or any title in remaining seasons
        if (query.isBlank()) {
            result
        } else {
            result.filter { group ->
                group.groupTitle.contains(query, ignoreCase = true) ||
                group.seasons.any { anime -> 
                    anime.displayTitle.contains(query, ignoreCase = true) || 
                    anime.titleRomaji.contains(query, ignoreCase = true) ||
                    anime.alternativeTitles.any { alt -> alt.contains(query, ignoreCase = true) }
                }
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    fun loadTrending() {
        viewModelScope.launch(guard) {
            _isTrendingLoading.value = true
            _trendingError.value = null
            try {
                val results = repository.getTrendingAnime()
                _trendingAnime.value = results
            } catch (e: Exception) {
                _trendingError.value = e.message ?: "Failed to load trending anime"
                _trendingAnime.value = emptyList()
            } finally {
                _isTrendingLoading.value = false
            }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeSearchQuery() {
        viewModelScope.launch(guard) {
            _searchQuery
                .debounce(300) // Much more responsive to spelling
                .distinctUntilChanged()
                .flatMapLatest { query ->
                    _searchError.value = null
                    if (query.isBlank()) {
                        _isSearchLoading.value = false
                        flowOf(emptyList())
                    } else {
                        _isSearchLoading.value = true
                        try {
                            val list = repository.searchAniList(query)
                            _isSearchLoading.value = false
                            flowOf(list)
                        } catch (e: Exception) {
                            _searchError.value = e.message ?: "Failed search anime"
                            _isSearchLoading.value = false
                            flowOf(emptyList())
                        }
                    }
                }
                .collect { results ->
                    _searchResults.value = results
                }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setMyListSearchQuery(query: String) {
        _myListSearchQuery.value = query
    }

    fun setMyListStatusFilter(status: WatchStatus?) {
        _myListStatusFilter.value = status
    }

    fun expandAllGroups(groupIds: Collection<String>) {
        _expandedGroupIds.value = groupIds.toSet()
    }

    fun collapseAllGroups() {
        _expandedGroupIds.value = emptySet()
    }

    fun toggleGroupExpanded(groupId: String) {
        val current = _expandedGroupIds.value
        _expandedGroupIds.value = if (current.contains(groupId)) {
            current - groupId
        } else {
            current + groupId
        }
    }

    fun loadAnimeDetails(aniListId: Int) {
        viewModelScope.launch(guard) {
            _isDetailsLoading.value = true
            _potentialWatchLink.value = null
            _detailsError.value = null
            try {
                // 1. Get main anime details and sister relations from API/DB
                val (details, apiRelations) = repository.getAnimeWithRelations(aniListId)
                _selectedAnime.value = details

                if (details != null) {
                    // Determine related sister seasons in group directly
                    val rawSisterList = mutableListOf<Anime>()
                    rawSisterList.add(details)
                    rawSisterList.addAll(apiRelations)

                    // Fetch current local details of sisters to keep accurate watched statuses
                    // Read the saved list once. (stateIn(viewModelScope) started a new collector
                    // on every details load that was never cancelled.)
                    val groupedSeasons = repository.getSavedAnimeFlow()
                        .first()
                        .filter { it.groupId == details.groupId && it.aniListId != details.aniListId }
                    rawSisterList.addAll(groupedSeasons)

                    // Sort sister seasons sequentially by year first, then seasonIndex
                    val sortedSisters = rawSisterList.distinctBy { it.aniListId }
                        .sortedWith(compareBy<Anime> { it.seasonYear ?: 3000 }.thenBy { it.seasonIndex ?: 0 })
                    
                    _sisterSeasons.value = sortedSisters

                    // Update any already-saved related anime with the new synchronized groupId and groupTitle
                    for (sister in sortedSisters) {
                        val local = repository.getLocalAnime(sister.aniListId)
                        if (local != null && (local.groupId != sister.groupId || local.groupTitle != sister.groupTitle)) {
                            repository.updateGroup(sister.aniListId, sister.groupId, sister.groupTitle)
                        }
                    }

                    // Perform watch url matching check if not already configured
                    if (details.watchUrl == null) {
                        val bestMatch = watchProvider.findBestMatch(details)
                        if (bestMatch != null) {
                            if (bestMatch.confidence >= 0.85) {
                                // Perfect match! Save automatically with no popups
                                // (updateWatchUrl silently did nothing for anime not saved yet)
                                val updated = repository.updateUserState(details, prune = false) {
                                    it.copy(watchUrl = bestMatch.url, watchLinkConfidence = bestMatch.confidence)
                                }
                                refreshSelected(details.aniListId, updated)
                            } else if (bestMatch.confidence >= 0.55) {
                                // Possible match, let user confirm
                                _potentialWatchLink.value = bestMatch
                            }
                        }
                    }
                } else {
                    _sisterSeasons.value = emptyList()
                }
            } catch (e: Exception) {
                _detailsError.value = e.message ?: "Failed searching detailed information"
                _selectedAnime.value = null
                _sisterSeasons.value = emptyList()
            } finally {
                _isDetailsLoading.value = false
            }
        }
    }

    fun incrementEpisode(anime: Anime) = stepEpisode(anime, +1)

    fun decrementEpisode(anime: Anime) = stepEpisode(anime, -1)

    private fun stepEpisode(anime: Anime, delta: Int) {
        viewModelScope.launch(guard) {
            val wasTracked = repository.getLocalAnime(anime.aniListId)?.watchStatus != null
            // One transaction, based on the stored count: rapid taps can no longer overwrite each other.
            val updated = repository.stepEpisode(anime, delta)
            refreshSelected(anime.aniListId, updated)
            if (delta > 0 && !wasTracked && updated?.watchStatus != null) {
                autoSaveSisters(anime)
            }
        }
    }

    fun updateStatus(anime: Anime, status: WatchStatus?) {
        viewModelScope.launch(guard) {
            val wasTracked = repository.getLocalAnime(anime.aniListId)?.watchStatus != null
            val updated = repository.updateUserState(anime, prune = true) { it.copy(watchStatus = status) }
            refreshSelected(anime.aniListId, updated)
            if (!wasTracked && status != null) {
                autoSaveSisters(anime)
            }
        }
    }

    /**
     * Pushes a saved change to every screen that shows this anime: the details screen (only when
     * it is showing this anime) and the Discover lists, whose cards are otherwise snapshots.
     */
    private fun refreshSelected(aniListId: Int, updated: Anime?) {
        fun patch(a: Anime): Anime = if (a.aniListId != aniListId) a else a.copy(
            watchedEpisodes = updated?.watchedEpisodes ?: 0,
            watchStatus = updated?.watchStatus,
            watchUrl = updated?.watchUrl ?: a.watchUrl,
            watchLinkConfidence = updated?.watchLinkConfidence ?: a.watchLinkConfidence,
            episodeUrl = updated?.episodeUrl ?: a.episodeUrl
        )
        _selectedAnime.value?.let { _selectedAnime.value = patch(it) }
        _trendingAnime.value = _trendingAnime.value.map(::patch)
        _searchResults.value = _searchResults.value.map(::patch)
        _historyResults.value = _historyResults.value.map(::patch)
    }

    /**
     * When a show is first added to the list, add its other main seasons as PLANNED.
     * Movies, OVAs and specials are no longer added automatically, and this runs only on the first
     * add, so a season the user removed is not brought back on every episode tap.
     */
    private suspend fun autoSaveSisters(anime: Anime) {
        if (_selectedAnime.value?.aniListId != anime.aniListId) return  // sisters belong to the details screen
        val mainSeasonFormats = setOf("TV", "TV_SHORT", "ONA")
        for (sister in _sisterSeasons.value) {
            if (sister.aniListId == anime.aniListId) continue
            if (sister.format?.uppercase() !in mainSeasonFormats) continue
            repository.updateUserState(sister, prune = false) { current ->
                if (current.watchStatus == null && current.watchedEpisodes == 0) {
                    current.copy(watchStatus = WatchStatus.PLANNED)
                } else {
                    current
                }
            }
        }
    }

    fun confirmWatchUrl(url: String, confidence: Double) {
        val current = _selectedAnime.value ?: return
        viewModelScope.launch(guard) {
            val updated = repository.updateUserState(current, prune = false) {
                it.copy(watchUrl = url, watchLinkConfidence = confidence)
            }
            _potentialWatchLink.value = null
            refreshSelected(current.aniListId, updated)
        }
    }

    fun declineWatchUrl() {
        _potentialWatchLink.value = null
    }

    fun updateCustomWatchUrls(watchUrl: String?, episodeUrl: String?) {
        val current = _selectedAnime.value ?: return
        viewModelScope.launch(guard) {
            val updated = repository.updateUserState(current, prune = false) {
                it.copy(watchUrl = watchUrl, episodeUrl = episodeUrl, watchLinkConfidence = 1.0)
            }
            refreshSelected(current.aniListId, updated)
        }
    }

    /**
     * Groups the tracked shows by franchise using AniList's relation graph (FranchiseResolver - same rules
     * as the PC app). Shows whose relation data isn't loaded yet appear on their own until it arrives.
     */
    private fun groupByFranchise(list: List<Anime>, nodes: List<FranchiseNode>): List<SeasonGroup> {
        val tracked = list.filter { it.isTracked }
        val byId = tracked.associateBy { it.aniListId }
        val cache = nodes.associateBy { it.id }.toMutableMap()
        for (a in tracked) {
            if (a.aniListId !in cache) {
                cache[a.aniListId] = FranchiseNode(
                    a.aniListId, a.format, null, a.episodes, a.titleRomaji, a.titleEnglish,
                    a.seasonYear, null, null, emptyList(), 0
                )
            }
        }
        return FranchiseResolver.group(byId.keys, cache).map { g ->
            val seasons = g.items.mapNotNull { byId[it.id] }
            val last = g.items.filter { it.season != null }.lastOrNull()?.let { byId[it.id] }
            val next = g.nextMissing.firstOrNull()
            SeasonGroup(
                groupId = "f_${g.id}",
                groupTitle = g.title,
                seasons = seasons,
                labels = g.items.associate { it.id to it.label },
                earlierMissing = g.earlierMissing,
                nextMissing = g.nextMissing,
                movies = g.movies,
                newSeason = last?.watchStatus == WatchStatus.COMPLETED &&
                    next != null && next.status in setOf("RELEASING", "FINISHED")
            )
        }.sortedWith(compareByDescending<SeasonGroup> { it.newSeason }.thenBy { it.groupTitle.lowercase() })
    }

    private fun FranchiseItem.toAnime() = Anime(
        aniListId = id, titleRomaji = title, titleEnglish = title, episodes = episodes,
        format = format, seasonYear = year
    )

    /** "Not on your list: Season 1, Season 2" -> mark them all watched in one tap. */
    fun markSeasonsWatched(items: List<FranchiseItem>) {
        for (item in items) {
            val anime = item.toAnime()
            if (item.episodes != null) setProgress(anime, item.episodes, WatchStatus.COMPLETED)
            else updateStatus(anime, WatchStatus.COMPLETED)
        }
        _userMessage.value = "Marked ${items.size} season(s) as watched"
    }

    /** Next / announced season -> add it to the list as Planned. */
    fun addToPlanned(item: FranchiseItem) {
        updateStatus(item.toAnime(), WatchStatus.PLANNED)
        _userMessage.value = "Added ${item.label} to your list"
    }
}
