package com.example.animetracker.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.animetracker.data.database.AnimeDatabase
import com.example.animetracker.data.network.AniListApi
import com.example.animetracker.data.repository.AnimeRepository
import com.example.animetracker.data.repository.AnimeRepositoryImpl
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AnimeViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: AnimeRepository
    private val watchProvider = AniPlusWatchProvider()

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

    private val _collapsedGroupIds = MutableStateFlow<Set<String>>(emptySet())
    val collapsedGroupIds: StateFlow<Set<String>> = _collapsedGroupIds.asStateFlow()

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
        val database = AnimeDatabase.getDatabase(application)
        val api = AniListApi.create()
        repository = AnimeRepositoryImpl(api, database.animeDao())

        loadTrending()
        observeSearchQuery()
    }

    // My List grouped reactive State (filtered dynamic result with Status and Search Support)
    val savedGroupedAnime: StateFlow<List<SeasonGroup>> = combine(
        repository.getSavedAnimeFlow().mapSavedToGrouped(),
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
        viewModelScope.launch {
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
        viewModelScope.launch {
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

    fun toggleGroupExpanded(groupId: String) {
        val current = _collapsedGroupIds.value
        _collapsedGroupIds.value = if (current.contains(groupId)) {
            current - groupId
        } else {
            current + groupId
        }
    }

    fun loadAnimeDetails(aniListId: Int) {
        viewModelScope.launch {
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
                    val groupedSeasons = repository.getSavedAnimeFlow()
                        .stateIn(viewModelScope)
                        .value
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
                            repository.saveAnime(local.copy(groupId = sister.groupId, groupTitle = sister.groupTitle))
                        }
                    }

                    // Perform watch url matching check if not already configured
                    if (details.watchUrl == null) {
                        val bestMatch = watchProvider.findBestMatch(details)
                        if (bestMatch != null) {
                            if (bestMatch.confidence >= 0.85) {
                                // Perfect match! Save automatically with no popups
                                repository.updateWatchUrl(details.aniListId, bestMatch.url, bestMatch.confidence)
                                // Reload to show watch url
                                val reloaded = repository.getAnimeDetails(aniListId)
                                _selectedAnime.value = reloaded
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

    fun incrementEpisode(anime: Anime) {
        viewModelScope.launch {
            val nextEpisode = anime.watchedEpisodes + 1
            val maxEpisodes = anime.episodes ?: Int.MAX_VALUE
            if (nextEpisode <= maxEpisodes) {
                // If it is our first episode, automatically mark PLANNED if no status is chosen
                var status = anime.watchStatus
                if (status == null) {
                    status = WatchStatus.WATCHING
                } else if (status == WatchStatus.PLANNED) {
                    status = WatchStatus.WATCHING
                }
                
                if (nextEpisode == anime.episodes) {
                    status = WatchStatus.COMPLETED
                }
                
                val updatedEpisodeUrl = calculateNextEpisodeUrl(anime.episodeUrl, anime.watchedEpisodes, nextEpisode)

                // Make sure we save it first if it wasn't saved yet
                repository.saveAnime(anime.copy(watchedEpisodes = nextEpisode, watchStatus = status, episodeUrl = updatedEpisodeUrl))
                repository.updateWatchedEpisodes(anime.aniListId, nextEpisode)
                repository.updateWatchStatus(anime.aniListId, status)
                if (updatedEpisodeUrl != null) {
                    repository.updateEpisodeUrl(anime.aniListId, updatedEpisodeUrl)
                }

                // Refresh Details view model
                _selectedAnime.value = _selectedAnime.value?.copy(watchedEpisodes = nextEpisode, watchStatus = status, episodeUrl = updatedEpisodeUrl)

                // Refresh the whole relations dataset to ensure sister seasons display correctly
                val (reloaded, _) = repository.getAnimeWithRelations(anime.aniListId)
                if (reloaded != null) {
                    _selectedAnime.value = reloaded
                }

                // Automate bulk-adding related seasons and OVA/movies
                autoSaveSistersIfTracked(anime, status)
            }
        }
    }

    fun decrementEpisode(anime: Anime) {
        viewModelScope.launch {
            val prevEpisode = anime.watchedEpisodes - 1
            if (prevEpisode >= 0) {
                var status = anime.watchStatus
                
                val updatedEpisodeUrl = calculateNextEpisodeUrl(anime.episodeUrl, anime.watchedEpisodes, prevEpisode)

                repository.saveAnime(anime.copy(watchedEpisodes = prevEpisode, watchStatus = status, episodeUrl = updatedEpisodeUrl))
                repository.updateWatchedEpisodes(anime.aniListId, prevEpisode)
                if (updatedEpisodeUrl != null) {
                    repository.updateEpisodeUrl(anime.aniListId, updatedEpisodeUrl)
                }

                // Refresh Details view model
                _selectedAnime.value = _selectedAnime.value?.copy(watchedEpisodes = prevEpisode, watchStatus = status, episodeUrl = updatedEpisodeUrl)

                val (reloaded, _) = repository.getAnimeWithRelations(anime.aniListId)
                if (reloaded != null) {
                    _selectedAnime.value = reloaded
                }
            }
        }
    }

    fun updateStatus(anime: Anime, status: WatchStatus?) {
        viewModelScope.launch {
            repository.saveAnime(anime.copy(watchStatus = status))
            repository.updateWatchStatus(anime.aniListId, status)
            _selectedAnime.value = _selectedAnime.value?.copy(watchStatus = status)

            // Automate bulk-adding related seasons and OVA/movies
            autoSaveSistersIfTracked(anime, status)
        }
    }

    private fun calculateNextEpisodeUrl(currentUrl: String?, currentEpNum: Int, targetEpNum: Int): String? {
        if (currentUrl == null) return null
        val regex = Regex("https://aniplus.co/episode/(\\d+)")
        val match = regex.find(currentUrl)
        if (match != null) {
            val currentEpIdStr = match.groupValues[1]
            val currentEpId = currentEpIdStr.toIntOrNull() ?: return currentUrl
            
            val epNum = if (currentEpNum > 0) currentEpNum else 1
            val baseId = currentEpId - epNum + 1
            
            val targetEpId = baseId + targetEpNum - 1
            return "https://aniplus.co/episode/$targetEpId"
        }
        return currentUrl
    }

    private fun autoSaveSistersIfTracked(anime: Anime, status: WatchStatus?) {
        if (status != null) {
            val sisters = _sisterSeasons.value
            for (sister in sisters) {
                if (sister.aniListId != anime.aniListId) {
                    viewModelScope.launch {
                        val local = repository.getLocalAnime(sister.aniListId)
                        if (local == null || local.watchStatus == null) {
                            // Save sister associated media as PLANNED
                            val updatedSister = sister.copy(watchStatus = WatchStatus.PLANNED)
                            repository.saveAnime(updatedSister)
                            repository.updateWatchStatus(sister.aniListId, WatchStatus.PLANNED)
                        }
                    }
                }
            }
        }
    }

    fun confirmWatchUrl(url: String, confidence: Double) {
        val current = _selectedAnime.value
        if (current != null) {
            viewModelScope.launch {
                repository.saveAnime(current.copy(watchUrl = url, watchLinkConfidence = confidence))
                repository.updateWatchUrl(current.aniListId, url, confidence)
                _potentialWatchLink.value = null
                // Reload
                val reloaded = repository.getAnimeDetails(current.aniListId)
                _selectedAnime.value = reloaded
            }
        }
    }

    fun declineWatchUrl() {
        _potentialWatchLink.value = null
    }

    fun updateCustomWatchUrls(watchUrl: String?, episodeUrl: String?) {
        val current = _selectedAnime.value
        if (current != null) {
            viewModelScope.launch {
                val updatedData = current.copy(watchUrl = watchUrl, episodeUrl = episodeUrl, watchLinkConfidence = 1.0)
                repository.saveAnime(updatedData)
                repository.updateWatchUrl(current.aniListId, watchUrl, 1.0)
                repository.updateEpisodeUrl(current.aniListId, episodeUrl)
                
                // Reload
                val (reloaded, _) = repository.getAnimeWithRelations(current.aniListId)
                _selectedAnime.value = reloaded
            }
        }
    }

    private fun cleanGroupTitle(title: String): String {
        return title.split(Regex("(?i)\\b(season|part|cour|vostfr|arc|capitel|chapter|2nd|3rd|4th|5th|6th|7th|8th|s\\d+|final)\\b|\\(|\\d+nd|\\d+rd|\\d+th|\\d+st"))
            .first()
            .trim()
            .trimEnd { it == '-' || it == '_' || it == ':' || it == ' ' || it == ',' }
    }

    private fun areAnimeInSameFranchise(a: Anime, b: Anime): Boolean {
        // 1. Same groupId
        if (!a.groupId.isNullOrBlank() && !b.groupId.isNullOrBlank() && a.groupId == b.groupId) {
            return true
        }
        
        // 2. Clear title matches
        val titleA = (a.titleEnglish ?: a.titleRomaji).lowercase()
        val titleB = (b.titleEnglish ?: b.titleRomaji).lowercase()
        
        val cleanA = cleanGroupTitle(titleA).replace(Regex("[^a-z0-9\\s]"), "").trim()
        val cleanB = cleanGroupTitle(titleB).replace(Regex("[^a-z0-9\\s]"), "").trim()
        
        if (cleanA == cleanB && cleanA.isNotEmpty()) {
            return true
        }
        
        // 3. Substring match for substantial names
        if (cleanA.isNotEmpty() && cleanB.isNotEmpty()) {
            if (cleanA.contains(cleanB) || cleanB.contains(cleanA)) {
                // To avoid matching totally unrelated things like "Another" and "Another World", 
                // let's ensure they have a shared word of length at least 4 chars.
                val wordsA = cleanA.split(Regex("\\s+")).filter { it.length >= 4 }.toSet()
                val wordsB = cleanB.split(Regex("\\s+")).filter { it.length >= 4 }.toSet()
                val intersect = wordsA.intersect(wordsB)
                if (intersect.isNotEmpty()) {
                    val genericWords = setOf("game", "life", "world", "online", "another")
                    val uniqueMatches = intersect.filter { it !in genericWords }
                    if (uniqueMatches.isNotEmpty()) {
                        return true
                    }
                }
            }
        }
        
        return false
    }

    // Extension flow mapper to collect saved anime, group them offline and emit clean lists of SeasonGroup
    private fun kotlinx.coroutines.flow.Flow<List<Anime>>.mapSavedToGrouped(): kotlinx.coroutines.flow.Flow<List<SeasonGroup>> {
        return this.map { list ->
            // Filter list to active saves (watchStatus selected OR watchedEpisodes > 0)
            val savedList = list.filter { it.watchStatus != null || it.watchedEpisodes > 0 }
            
            val groups = mutableListOf<SeasonGroup>()
            
            for (anime in savedList) {
                // Find an existing group that matches
                val matchedGroup = groups.firstOrNull { g ->
                    g.seasons.any { areAnimeInSameFranchise(anime, it) }
                }
                
                if (matchedGroup != null) {
                    val updatedSeasons = (matchedGroup.seasons + anime).distinctBy { it.aniListId }
                    // Re-sort seasons of this group sequentially by year/seasonIndex
                    val sortedSeasons = updatedSeasons.sortedWith(
                        compareBy<Anime> { it.seasonYear ?: 3000 }.thenBy { it.seasonIndex ?: 0 }
                    )
                    
                    // Choose the shortest clean group title or oldest season's group title to keep groupTitle clean and unified
                    val firstSeason = sortedSeasons.first()
                    val unifiedTitle = firstSeason.groupTitle ?: cleanGroupTitle(firstSeason.titleEnglish ?: firstSeason.titleRomaji)
                    
                    // Maintain a unified groupId (prioritize the first non-null/non-empty or the database root ID)
                    val unifiedGroupId = sortedSeasons.find { !it.groupId.isNullOrBlank() }?.groupId ?: matchedGroup.groupId
                    
                    groups[groups.indexOf(matchedGroup)] = matchedGroup.copy(
                        groupId = unifiedGroupId,
                        groupTitle = unifiedTitle,
                        seasons = sortedSeasons
                    )
                } else {
                    val displayRaw = anime.titleEnglish ?: anime.titleRomaji
                    val cleanGTitle = anime.groupTitle ?: cleanGroupTitle(displayRaw)
                    val gId = anime.groupId ?: "group_${anime.aniListId}"
                    
                    groups.add(
                        SeasonGroup(
                            groupId = gId,
                            groupTitle = cleanGTitle,
                            seasons = listOf(anime)
                        )
                    )
                }
            }
            
            groups.sortedBy { it.groupTitle }
        }
    }
}
