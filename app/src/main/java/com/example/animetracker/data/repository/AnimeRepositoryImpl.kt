package com.example.animetracker.data.repository

import androidx.room.withTransaction
import com.example.animetracker.data.database.AnimeDao
import com.example.animetracker.data.database.AnimeDatabase
import com.example.animetracker.data.database.FranchiseNodeEntity
import com.example.animetracker.data.franchise.FranchiseNode
import com.example.animetracker.data.franchise.FranchiseResolver
import kotlinx.coroutines.sync.withLock
import com.example.animetracker.data.database.AnimeEntity
import com.example.animetracker.data.network.AniListApi
import com.example.animetracker.data.network.AniListMedia
import com.example.animetracker.data.network.AniListQueries
import com.example.animetracker.data.network.AniListRequest
import com.example.animetracker.data.watch.AniPlusWatchProvider
import com.example.animetracker.domain.model.Anime
import com.example.animetracker.domain.model.WatchStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

class AnimeRepositoryImpl(
    private val api: AniListApi,
    private val db: AnimeDatabase
) : AnimeRepository {

    private val dao: AnimeDao = db.animeDao()
    private val franchiseDao = db.franchiseDao()
    private val franchiseMutex = kotlinx.coroutines.sync.Mutex()

    // In-memory caches to survive screen switches and reduce AniList API calls
    private val rawDetailsCache = java.util.concurrent.ConcurrentHashMap<Int, Anime>()
    private val rawRelationsCache = java.util.concurrent.ConcurrentHashMap<Int, Pair<Anime, List<Anime>>>()
    private var rawTrendingCache: List<Anime>? = null
    private var lastTrendingFetchTime = 0L

    override suspend fun getTrendingAnime(): List<Anime> {
        val now = System.currentTimeMillis()
        val cached = rawTrendingCache
        if (cached != null && now - lastTrendingFetchTime < 15 * 60 * 1000) { // 15-minute cache
            return cached.map { mergeWithLocal(it) }
        }

        val req = AniListRequest(
            query = AniListQueries.TRENDING_QUERY,
            variables = mapOf("page" to 1, "perPage" to 15)
        )
        try {
            val res = api.getTrending(req)
            if (res.isSuccessful) {
                val mediaList = res.body()?.data?.Page?.media ?: emptyList()
                val parsed = mediaList.map { mapMediaToAnime(it) }
                rawTrendingCache = parsed
                lastTrendingFetchTime = now
                return parsed.map { mergeWithLocal(it) }
            } else {
                if (cached != null) {
                    return cached.map { mergeWithLocal(it) }
                }
                val errorMsg = res.errorBody()?.string() ?: "Response code ${res.code()}"
                throw Exception("AniList API Error: $errorMsg")
            }
        } catch (e: Exception) {
            if (cached != null) {
                return cached.map { mergeWithLocal(it) }
            }
            throw e
        }
    }

    override suspend fun searchAniList(query: String): List<Anime> {
        if (query.isBlank()) return emptyList()
        val req = AniListRequest(
            query = AniListQueries.SEARCH_QUERY,
            variables = mapOf("search" to query, "page" to 1, "perPage" to 20)
        )
        val res = api.searchAnime(req)
        if (res.isSuccessful) {
            val mediaList = res.body()?.data?.Page?.media ?: emptyList()
            val parsedList = mediaList.map { mapMediaToAnime(it) }
            // Populate details cache
            parsedList.forEach { rawDetailsCache[it.aniListId] = it }
            return parsedList.map { mergeWithLocal(it) }
        } else {
            val errorMsg = res.errorBody()?.string() ?: "Response code ${res.code()}"
            throw Exception("AniList API Error: $errorMsg")
        }
    }

    override suspend fun getAnimeDetails(aniListId: Int): Anime? {
        val cached = rawDetailsCache[aniListId]
        if (cached != null) {
            return mergeWithLocal(cached)
        }

        val req = AniListRequest(
            query = AniListQueries.DETAILS_QUERY,
            variables = mapOf("id" to aniListId)
        )
        val res = api.getAnimeDetails(req)
        if (res.isSuccessful) {
            val media = res.body()?.data?.Media
            return if (media != null) {
                val mainAnime = mapMediaToAnime(media)
                rawDetailsCache[aniListId] = mainAnime
                mergeWithLocal(mainAnime)
            } else null
        } else {
            val errorMsg = res.errorBody()?.string() ?: "Response code ${res.code()}"
            throw Exception("AniList API Error: $errorMsg")
        }
    }

    override suspend fun getAnimeWithRelations(aniListId: Int): Pair<Anime?, List<Anime>> {
        // 1. Direct cache check
        val cachedDirect = rawRelationsCache[aniListId]
        if (cachedDirect != null) {
            val mergedMain = mergeWithLocal(cachedDirect.first)
            val mergedSisters = cachedDirect.second.map { mergeWithLocal(it) }
            return Pair(mergedMain, mergedSisters)
        }
        
        // 2. Transitive franchise group cache check
        val cachedGroup = rawRelationsCache.values.find { (main, sisters) ->
            main.aniListId == aniListId || sisters.any { it.aniListId == aniListId }
        }
        if (cachedGroup != null) {
            val allInGroup = listOf(cachedGroup.first) + cachedGroup.second
            val targetMain = allInGroup.find { it.aniListId == aniListId }
            if (targetMain != null) {
                val targetSisters = allInGroup.filter { it.aniListId != aniListId }
                // Save to cache for quick direct lookup next time
                rawRelationsCache[aniListId] = Pair(targetMain, targetSisters)
                return Pair(mergeWithLocal(targetMain), targetSisters.map { mergeWithLocal(it) })
            }
        }

        // 3. Fallback to API with lower maxApiCalls limit to avoid 429 rate limits
        val fetchedIds = mutableSetOf<Int>()
        val allRelatedAnime = mutableMapOf<Int, Anime>()
        val queue = ArrayDeque<Int>()
        queue.add(aniListId)
        
        var apiCallsCount = 0
        val maxApiCalls = 3 // Protect rate limit
        
        val animeFormats = setOf("TV", "TV_SHORT", "MOVIE", "SPECIAL", "OVA", "ONA")
        
        var mainGroupTitle: String? = null
        
        while (queue.isNotEmpty() && apiCallsCount < maxApiCalls) {
            val currentId = queue.removeFirst()
            if (fetchedIds.contains(currentId)) continue
            fetchedIds.add(currentId)
            
            try {
                val req = AniListRequest(
                    query = AniListQueries.DETAILS_QUERY,
                    variables = mapOf("id" to currentId)
                )
                val res = api.getAnimeDetails(req)
                if (res.isSuccessful) {
                    apiCallsCount++
                    val media = res.body()?.data?.Media
                    if (media != null) {
                        val mapped = mapMediaToAnime(media)
                        rawDetailsCache[currentId] = mapped
                        
                        val merged = mergeWithLocal(mapped)
                        allRelatedAnime[currentId] = merged
                        
                        if (currentId == aniListId) {
                            mainGroupTitle = merged.displayTitle
                        }
                        
                        // Process relations recursively
                        media.relations?.edges?.forEach { edge ->
                            val node = edge.node
                            val relationType = edge.relationType
                            if (node != null && relationType != null) {
                                // Filter out non-anime formats (like MANGA or NOVEL)
                                val formatUpper = node.format?.uppercase()
                                if (formatUpper != null && formatUpper in animeFormats) {
                                    val nodeTitle = node.title?.english ?: node.title?.romaji ?: ""
                                    val isRelevantFranchise = mainGroupTitle == null || isFranchiseTitleMatch(mainGroupTitle!!, nodeTitle)
                                    
                                    if (isRelevantFranchise) {
                                        if (relationType == "PREQUEL" || relationType == "SEQUEL" || relationType == "ALTERNATIVE" || relationType == "PARENT") {
                                            if (!fetchedIds.contains(node.id) && !queue.contains(node.id)) {
                                                queue.add(node.id)
                                            }
                                        }
                                        
                                        val parsedNode = mapMediaToAnime(node, relationType)
                                        rawDetailsCache[parsedNode.aniListId] = parsedNode
                                        
                                        val mergedNode = mergeWithLocal(parsedNode)
                                        if (!allRelatedAnime.containsKey(mergedNode.aniListId)) {
                                            allRelatedAnime[mergedNode.aniListId] = mergedNode
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (res.code() == 429) {
                    break
                }
            } catch (e: Exception) {
                // Keep resolving robustly
            }
        }
        
        // Find the main anime in our mapped set
        val mainAnime = allRelatedAnime[aniListId]
        if (mainAnime == null) {
            val localDetails = rawDetailsCache[aniListId] ?: dao.getAnimeByAniListId(aniListId)?.toDomain()
            if (localDetails != null) {
                return Pair(mergeWithLocal(localDetails), emptyList())
            }
            return Pair(null, emptyList())
        }
        
        // Let's identify the franchise root / earliest season
        val candidateRoots = allRelatedAnime.values.toList()
        
        // Determine earliest season, prioritizing TV formatting as the main name, then ONA, then OVA, then MOVIE
        val rootAnime = candidateRoots.sortedWith(
            compareBy<Anime> { 
                when (it.format?.uppercase()) {
                    "TV" -> 0
                    "ONA" -> 1
                    "OVA" -> 2
                    "MOVIE" -> 3
                    else -> 4
                }
            }.thenBy { it.seasonYear ?: 3000 }.thenBy { it.seasonIndex ?: 1 }.thenBy { it.aniListId }
        ).firstOrNull() ?: mainAnime
        
        val rootId = rootAnime.aniListId
        val calculatedGroupId = "group_$rootId"
        val calculatedGroupTitle = rootAnime.displayTitle
            .split(Regex("(?i)\\b(season|part|cour|vostfr|arc|capitel|chapter|2nd|3rd|4th|5th|6th|7th|8th|s\\d+)\\b|\\(|\\d+nd|\\d+rd|\\d+th|\\d+st"))
            .first()
            .trim()
            .trimEnd { it == '-' || it == '_' || it == ':' || it == ' ' }
            
        // Update all related anime with this programmatically derived groupId and groupTitle!
        val updatedRelatedList = allRelatedAnime.values.map { anim ->
            anim.copy(
                groupId = calculatedGroupId,
                groupTitle = calculatedGroupTitle
            )
        }
        
        val updatedMain = updatedRelatedList.first { it.aniListId == aniListId }
        val finalSisters = updatedRelatedList.filter { it.aniListId != aniListId }
        
        val rawRelatedList = updatedRelatedList.map { anim ->
            val rawFromCache = rawDetailsCache[anim.aniListId]
            rawFromCache?.copy(groupId = anim.groupId, groupTitle = anim.groupTitle) ?: anim.copy(
                watchedEpisodes = 0,
                watchStatus = null,
                watchUrl = null,
                episodeUrl = null
            )
        }
        val rawMain = rawRelatedList.first { it.aniListId == aniListId }
        val rawSisters = rawRelatedList.filter { it.aniListId != aniListId }
        rawRelationsCache[aniListId] = Pair(rawMain, rawSisters)
        
        return Pair(updatedMain, finalSisters)
    }

    override fun getSavedAnimeFlow(): Flow<List<Anime>> {
        return dao.getAllSavedAnimeFlow().map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override fun getAnimeByIdLocalFlow(aniListId: Int): Flow<Anime?> {
        return dao.getAnimeByAniListIdFlow(aniListId).map { it?.toDomain() }
    }

    override suspend fun getLocalAnime(aniListId: Int): Anime? {
        return dao.getAnimeByAniListId(aniListId)?.toDomain()
    }

    override var onUserStateChanged: (() -> Unit)? = null

    override fun franchiseNodesFlow() = franchiseDao.allFlow().map { list -> list.map { it.toNode() } }

    override suspend fun refreshFranchises(listIds: Collection<Int>) = franchiseMutex.withLock {
        if (listIds.isEmpty()) return@withLock
        val cache = franchiseDao.all().associate { it.id to it.toNode() }.toMutableMap()
        val fetched = FranchiseResolver.crawl(listIds, cache, System.currentTimeMillis()) { ids -> fetchNodes(ids) }
        if (fetched.isNotEmpty()) franchiseDao.insertAll(fetched.map { FranchiseNodeEntity.from(it) })
    }

    /** One AniList request per 50 ids. */
    private suspend fun fetchNodes(ids: List<Int>): List<FranchiseNode> {
        val now = System.currentTimeMillis()
        return ids.chunked(50).flatMap { chunk ->
            val res = api.searchAnime(AniListRequest(AniListQueries.FRANCHISE_QUERY, mapOf("ids" to chunk)))
            if (!res.isSuccessful) throw Exception("AniList error ${res.code()}")
            res.body()?.data?.Page?.media.orEmpty().map { m ->
                FranchiseNode(
                    id = m.id, format = m.format, status = m.status, episodes = m.episodes,
                    titleRomaji = m.title?.romaji, titleEnglish = m.title?.english,
                    startYear = m.startDate?.year, startMonth = m.startDate?.month, startDay = m.startDate?.day,
                    relations = m.relations?.edges.orEmpty().mapNotNull { e ->
                        val n = e.node ?: return@mapNotNull null
                        val type = e.relationType ?: return@mapNotNull null
                        if (n.type != null && n.type != "ANIME") null else FranchiseNode.Relation(type, n.id, n.format)
                    },
                    fetchedAt = now
                )
            }
        }
    }

    override suspend fun updateGroup(aniListId: Int, groupId: String?, groupTitle: String?) {
        dao.updateGroup(aniListId, groupId, groupTitle)
    }

    override suspend fun stepEpisode(anime: Anime, delta: Int): Anime? {
        val result = db.withTransaction {
            val current = mergeWithLocal(anime)
            val target = current.watchedEpisodes + delta
            val max = current.episodes ?: Int.MAX_VALUE
            if (target < 0 || target > max) return@withTransaction Skipped

            var status = current.watchStatus
            if (delta > 0) {
                if (status == null || status == WatchStatus.PLANNED || status == WatchStatus.PAUSED) {
                    status = WatchStatus.WATCHING
                }
                if (current.episodes != null && target >= current.episodes) status = WatchStatus.COMPLETED
            } else if (status == WatchStatus.COMPLETED && current.episodes != null && target < current.episodes) {
                status = WatchStatus.WATCHING
            }

            val updated = current.copy(
                watchedEpisodes = target,
                watchStatus = status,
                episodeUrl = shiftEpisodeUrl(current, current.watchedEpisodes, target)
            )
            Written(writeUserState(current, updated, prune = true))
        }
        return when (result) {
            is Written -> { onUserStateChanged?.invoke(); result.anime }
            Skipped -> null
        }
    }

    override suspend fun updateUserState(
        anime: Anime,
        prune: Boolean,
        transform: (Anime) -> Anime
    ): Anime? {
        var changed = false
        val result = db.withTransaction {
            val current = mergeWithLocal(anime)
            val updated = transform(current)
            changed = isListChange(current, updated)
            writeUserState(current, updated, prune)
        }
        if (changed) onUserStateChanged?.invoke()
        return result
    }

    private sealed interface StepResult
    private object Skipped : StepResult
    private class Written(val anime: Anime?) : StepResult

    private fun isListChange(before: Anime, after: Anime): Boolean =
        before.watchStatus != after.watchStatus || before.watchedEpisodes != after.watchedEpisodes

    /**
     * Must run inside a transaction. Returns null when the entry was removed from the list.
     * Status/progress changes are flagged for AniList upload. A removed entry that is already on
     * AniList is kept as an empty "tombstone" row (hidden from My List) until the sync deletes it
     * there too.
     */
    private suspend fun writeUserState(before: Anime, after: Anime, prune: Boolean): Anime? {
        val existing = dao.getAnimeByAniListId(after.aniListId)
        val listChanged = isListChange(before, after)
        val pending = listChanged || (existing?.pendingSync ?: false)
        val stamp = if (listChanged) System.currentTimeMillis() else (existing?.localUpdatedAt ?: 0L)

        if (prune && !after.isTracked) {
            val remoteId = existing?.remoteEntryId
            if (remoteId == null) {
                dao.deleteAnimeByAniListId(after.aniListId)
                return null
            }
            dao.insertAnime(
                AnimeEntity.fromDomain(after.copy(remoteEntryId = remoteId))
                    .copy(pendingSync = true, localUpdatedAt = stamp)
            )
            return null
        }

        dao.insertAnime(
            AnimeEntity.fromDomain(after.copy(remoteEntryId = existing?.remoteEntryId ?: after.remoteEntryId))
                .copy(pendingSync = pending, localUpdatedAt = stamp)
        )
        return after
    }

    /**
     * Keeps the "continue watching" link in step with the progress counter.
     * Prefers a verified per-show mapping; otherwise shifts an aniplus /episode/<id> link by the
     * episode difference (aniplus usually numbers a season's episodes consecutively).
     * The link always points at an episode >= 1, so going back to 0 watched never lands on the
     * previous show's last episode.
     */
    private fun shiftEpisodeUrl(anime: Anime, fromEpisode: Int, toEpisode: Int): String? {
        val targetEp = toEpisode.coerceAtLeast(1)
        AniPlusWatchProvider.getAutoEpisodeLink(anime, targetEp)?.let { return it }

        val currentUrl = anime.episodeUrl ?: return null
        val match = EPISODE_URL_REGEX.find(currentUrl) ?: return currentUrl
        val currentId = match.groupValues[2].toIntOrNull() ?: return currentUrl
        val fromEp = fromEpisode.coerceAtLeast(1)
        val targetId = currentId + (targetEp - fromEp)
        if (targetId <= 0) return currentUrl
        return "${match.groupValues[1]}$targetId"
    }

    private companion object {
        val EPISODE_URL_REGEX = Regex("""^(https?://(?:www\.)?aniplus\.co/episode/)(\d+)""")
    }

    private suspend fun mergeWithLocal(anime: Anime): Anime {
        val local = dao.getAnimeByAniListId(anime.aniListId)
        return if (local != null) {
            anime.copy(
                watchedEpisodes = local.watchedEpisodes,
                watchStatus = local.watchStatus?.let {
                    try { WatchStatus.valueOf(it) } catch (e: Exception) { null }
                },
                watchUrl = local.watchUrl,
                watchLinkConfidence = local.watchLinkConfidence,
                episodeUrl = local.episodeUrl,
                groupId = local.groupId ?: anime.groupId,
                customGroupId = local.customGroupId,
                groupTitle = local.groupTitle ?: anime.groupTitle,
                remoteEntryId = local.remoteEntryId
            )
        } else {
            anime
        }
    }

    /** Maps AniList media to a domain Anime with no user state (also used by the sync). */
    fun mapMediaToAnime(media: AniListMedia, relationType: String? = null): Anime {
        val altTitles = media.synonyms ?: emptyList()
        val rawTitle = media.title?.english ?: media.title?.romaji ?: "Unknown"
        
        val calcGroupTitle = cleanGroupTitle(rawTitle)
        val normalizedId = calcGroupTitle.lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .trim()
        val calcGroupId = if (normalizedId.isNotEmpty()) "group_$normalizedId" else "group_${media.id}"
        val seasonIdx = parseSeasonIndex(rawTitle)

        return Anime(
            aniListId = media.id,
            titleRomaji = media.title?.romaji ?: "Unknown",
            titleEnglish = media.title?.english,
            alternativeTitles = altTitles,
            description = cleanHtml(media.description),
            coverImageUrl = media.coverImage?.large,
            bannerImageUrl = media.bannerImage,
            episodes = media.episodes,
            watchedEpisodes = 0,
            watchStatus = null,
            seasonYear = media.seasonYear,
            season = media.season,
            averageScore = media.averageScore,
            relationType = relationType,
            groupId = calcGroupId,
            groupTitle = calcGroupTitle,
            seasonIndex = seasonIdx,
            format = media.format
        )
    }

    private fun cleanHtml(text: String?): String? {
        if (text == null) return null
        return text
            .replace(Regex("<br\\s*/?>"), "\n")
            .replace(Regex("<[^>]*>"), "")
            .trim()
    }

    private fun cleanGroupTitle(title: String): String {
        return title.split(Regex("(?i)\\b(season|part|cour|vostfr|arc|capitel|chapter|2nd|3rd|4th|5th|6th|7th|8th|s\\d+)\\b|\\(|\\d+nd|\\d+rd|\\d+th|\\d+st"))
            .first()
            .trim()
            .trimEnd { it == '-' || it == '_' || it == ':' || it == ' ' }
    }

    private fun parseSeasonIndex(title: String): Int {
        val lower = title.lowercase()
        // 1. check "season X"
        val r1 = Regex("season\\s*(\\d+)").find(lower)
        if (r1 != null) return r1.groupValues[1].toIntOrNull() ?: 1
        
        // 2. check "Xnd/Xth/etc season"
        val r2 = Regex("(\\d+)(?:st|nd|rd|th)\\s*season").find(lower)
        if (r2 != null) return r2.groupValues[1].toIntOrNull() ?: 1
        
        // 3. check "part X"
        val r3 = Regex("part\\s*(\\d+)").find(lower)
        if (r3 != null) return r3.groupValues[1].toIntOrNull() ?: 1
        
        // 4. check "sX" (e.g. s2, s3)
        val r4 = Regex("\\bs(\\d+)\\b").find(lower)
        if (r4 != null) return r4.groupValues[1].toIntOrNull() ?: 1

        // 5. Roman numerals
        if (lower.contains(Regex("\\bii\\b"))) return 2
        if (lower.contains(Regex("\\biii\\b"))) return 3
        if (lower.contains(Regex("\\biv\\b"))) return 4
        if (lower.contains(Regex("\\bv\\b"))) return 5

        return 1
    }

    private fun isFranchiseTitleMatch(mainGroup: String, candidate: String): Boolean {
        val cleanMain = mainGroup.lowercase().replace(Regex("[^a-z0-9\\s]"), "").trim()
        val cleanCand = candidate.lowercase().replace(Regex("[^a-z0-9\\s]"), "").trim()
        if (cleanMain.isEmpty() || cleanCand.isEmpty()) return false
        
        if (cleanCand.contains(cleanMain) || cleanMain.contains(cleanCand)) return true
        
        val mainWords = cleanMain.split(Regex("\\s+")).filter { it.length >= 4 && it != "season" && it != "part" && it != "cour" }.toSet()
        val candWords = cleanCand.split(Regex("\\s+")).filter { it.length >= 4 && it != "season" && it != "part" && it != "cour" }.toSet()
        
        val intersection = mainWords.intersect(candWords)
        return intersection.isNotEmpty()
    }
}
