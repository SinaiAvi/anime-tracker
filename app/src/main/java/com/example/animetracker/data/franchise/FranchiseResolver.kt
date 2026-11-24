package com.example.animetracker.data.franchise

/**
 * Franchise grouping from AniList's relation graph (not from titles).
 * Same rules as the PC app (Video Capture, franchise.py), so both show identical groups:
 *
 * - Story relations join entries into one franchise: PREQUEL, SEQUEL, PARENT, SIDE_STORY, SUMMARY,
 *   ALTERNATIVE, SPIN_OFF. Ignored: CHARACTER (crossovers, music videos), OTHER, ADAPTATION, SOURCE...
 * - The "main line" is the PREQUEL/SEQUEL chain, followed beyond the user's list (bounded), so seasons
 *   are numbered correctly and seasons that are out / announced but not on the list can be suggested.
 * - Seasons count TV / TV_SHORT main-line entries in airing order; a "Part 2+" / "Cour 2+" / "Kouhen"
 *   entry continues the season before it (Dr. STONE Science Future Cour 3 = Season 4 Part 3).
 */
data class FranchiseNode(
    val id: Int,
    val format: String?,
    val status: String?,
    val episodes: Int?,
    val titleRomaji: String?,
    val titleEnglish: String?,
    val startYear: Int?,
    val startMonth: Int?,
    val startDay: Int?,
    val relations: List<Relation>,
    val fetchedAt: Long
) {
    data class Relation(val type: String, val id: Int, val format: String?)

    val titles: List<String> get() = listOfNotNull(titleEnglish, titleRomaji)
}

data class FranchiseItem(
    val id: Int,
    val label: String,
    val season: Int?,
    val onList: Boolean,
    val status: String?,
    val format: String?,
    val year: Int?,
    val title: String,
    val episodes: Int?,
    val order: List<Int>
)

data class FranchiseGroup(
    val id: Int,
    val title: String,
    val items: List<FranchiseItem>,          // on the list, in watch (airing) order
    val missing: List<FranchiseItem>,        // main-line seasons not on the list
    val earlierMissing: List<FranchiseItem>, // ... before the furthest season on the list
    val nextMissing: List<FranchiseItem>,    // ... after it (next season, announced seasons)
    val movies: List<FranchiseItem> = emptyList()  // movies one hop from the main line, not on the list
)

object FranchiseResolver {
    val GROUP_RELATIONS = setOf("PREQUEL", "SEQUEL", "PARENT", "SIDE_STORY", "SUMMARY", "ALTERNATIVE", "SPIN_OFF")
    val MAIN_RELATIONS = setOf("PREQUEL", "SEQUEL")
    val SEASON_FORMATS = setOf("TV", "TV_SHORT")
    const val MAX_NODES = 400
    const val REFRESH_MS = 7L * 24 * 3600 * 1000

    /**
     * Makes sure [cache] holds every list entry and its whole main line; fetches what is missing or stale
     * through [fetch] (one batched AniList request per round). Returns the nodes that were fetched.
     */
    suspend fun crawl(
        listIds: Collection<Int>,
        cache: MutableMap<Int, FranchiseNode>,
        now: Long,
        fetch: suspend (List<Int>) -> List<FranchiseNode>
    ): List<FranchiseNode> {
        val fetched = mutableListOf<FranchiseNode>()
        var want = listIds.toSet()
        val seen = mutableSetOf<Int>()
        var rounds = 0
        while (want.isNotEmpty() && rounds < 15 && cache.size < MAX_NODES) {
            rounds++
            val missing = want.filter { id -> cache[id]?.let { now - it.fetchedAt > REFRESH_MS } ?: true }
            if (missing.isNotEmpty()) {
                for (node in fetch(missing)) {
                    cache[node.id] = node
                    fetched += node
                }
            }
            seen += want
            want = want.flatMap { id ->
                cache[id]?.relations.orEmpty().filter { it.type in MAIN_RELATIONS && it.id !in seen }.map { it.id }
            }.toSet()
        }
        // movies next to the main line (side stories / parent links), one hop only: suggested, never crawled from
        val movies = seen.flatMap { id ->
            cache[id]?.relations.orEmpty().filter { it.type in GROUP_RELATIONS && it.format == "MOVIE" }.map { it.id }
        }.toSet()
        val missingMovies = movies.filter { id -> cache[id]?.let { now - it.fetchedAt > REFRESH_MS } ?: true }
            .take(maxOf(0, MAX_NODES - cache.size))
        if (missingMovies.isNotEmpty()) {
            for (node in fetch(missingMovies)) {
                cache[node.id] = node
                fetched += node
            }
        }
        return fetched
    }

    fun group(listIds: Collection<Int>, cache: Map<Int, FranchiseNode>): List<FranchiseGroup> {
        val onList = listIds.toSet()
        val parent = HashMap<Int, Int>()
        fun find(x: Int): Int {
            var r = x
            while (parent.getOrPut(r) { r } != r) r = parent[r]!!
            var c = x
            while (parent[c] != r) { val n = parent[c]!!; parent[c] = r; c = n }
            return r
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[maxOf(ra, rb)] = minOf(ra, rb)
        }
        for (node in cache.values) {
            find(node.id)
            for (r in node.relations) {
                if (r.type in GROUP_RELATIONS && (r.id in cache || r.id in onList)) union(node.id, r.id)
            }
        }
        val components = onList.groupBy { find(it) }
        return components.map { (root, membersList) ->
            val members = membersList.toSet()
            val comp = cache.keys.filter { find(it) == root }.toSet() + members
            val nodes = comp.associateWith { cache[it] ?: stub(it) }
            val main = mainLine(nodes, members)
            val seasons = nodes.values.filter { it.id in main && it.format in SEASON_FORMATS }.sortedWith(dateOrder)
            val seasonNo = numberSeasons(seasons)
            val first = seasons.firstOrNull() ?: members.map { nodes.getValue(it) }.minWith(dateOrder)

            fun label(n: FranchiseNode): String {
                val sn = seasonNo[n.id]
                if (sn != null) {
                    if (seasons.size == 1) return "TV series"
                    return "Season ${sn.first}" + (sn.second?.let { " · " + partText(n, it) } ?: "")
                }
                var name = when (n.format) {
                    "MOVIE" -> "Movie"; "OVA" -> "OVA"; "ONA" -> "ONA"; "SPECIAL" -> "Special"
                    "TV_SHORT" -> "Short"; "MUSIC" -> "Music"; else -> "Related"
                }
                if (n.id !in main && n.relations.any { it.type == "SPIN_OFF" }) name = "Spin-off"
                return name + (n.startYear?.let { " ($it)" } ?: "")
            }

            fun item(n: FranchiseNode) = FranchiseItem(
                id = n.id, label = label(n), season = seasonNo[n.id]?.first, onList = n.id in onList,
                status = n.status, format = n.format, year = n.startYear,
                title = n.titleEnglish ?: n.titleRomaji ?: "#${n.id}", episodes = n.episodes, order = orderKey(n)
            )

            val items = members.map { item(nodes.getValue(it)) }.sortedWith(itemOrder)
            val missing = seasons.filter { it.id !in onList }.map { item(it) }
            val furthest = items.filter { it.season != null }.maxWithOrNull(itemOrder)
            val earlier = if (furthest == null) emptyList() else missing.filter { itemOrder.compare(it, furthest) < 0 }
            val next = if (furthest == null) missing else missing.filter { itemOrder.compare(it, furthest) > 0 }
            val movies = nodes.values.filter { it.id !in onList && it.format == "MOVIE" }.map { item(it) }
                .sortedWith(itemOrder)
            FranchiseGroup(first.id, baseName(first), items, missing, earlier, next, movies)
        }
    }

    fun numberSeasons(seasons: List<FranchiseNode>): Map<Int, Pair<Int, Int?>> {
        val out = LinkedHashMap<Int, Pair<Int, Int?>>()
        var season = 0
        for (n in seasons) {
            val part = partNumber(n)
            if (part != null && part >= 2 && season > 0) {
                out[n.id] = season to part
            } else {
                season++
                out[n.id] = season to part
            }
        }
        // a season split into parts: its first entry is "Part 1" even without it in the title; a season with
        // one entry has no part label (e.g. "4th Season Part 1 & 2" is one entry = Season 4)
        val count = out.values.groupingBy { it.first }.eachCount()
        for ((id, sp) in out.toMap()) out[id] = sp.first to (if ((count[sp.first] ?: 0) > 1) (sp.second ?: 1) else null)
        return out
    }

    /** "Part 2", or "Part 1 & 2" when one entry covers two parts (Slime "4th Season Part 1 & 2"). */
    fun partText(n: FranchiseNode, part: Int): String {
        val m = Regex("(?i)\\b(?:part|cour)\\s*(\\d+)\\s*(?:&|and|\\+)\\s*(\\d+)").find(n.titles.joinToString(" "))
        return if (m != null && m.groupValues[1].toInt() == part) "Part ${m.groupValues[1]} & ${m.groupValues[2]}"
        else "Part $part"
    }

    fun partNumber(n: FranchiseNode): Int? {
        val t = n.titles.joinToString(" ")
        Regex("(?i)\\b(part|cour)\\s*(\\d+)").find(t)?.let { return it.groupValues[2].toInt() }
        if (Regex("(?i)\\bkouhen\\b|second half").containsMatchIn(t)) return 2
        if (Regex("(?i)\\bzenpen\\b|first half").containsMatchIn(t)) return 1
        return null
    }

    fun baseName(n: FranchiseNode): String {
        for (name in n.titles) {
            var b = name.split(Regex(":| - | – |\\(")).first()
            b = b.replace(
                Regex("(?i)\\b(\\d+(st|nd|rd|th)\\s+season|season\\s*\\d+|part\\s*\\d+|cour\\s*\\d+|final\\s+season|the\\s+movie|movie)\\b"),
                " "
            )
            b = b.replace(Regex("\\s+"), " ").trim(' ', '-', '–', ',', '.')
            if (b.length >= 2) return b
        }
        return n.titles.firstOrNull() ?: "#${n.id}"
    }

    private fun mainLine(nodes: Map<Int, FranchiseNode>, members: Set<Int>): Set<Int> {
        val adj = HashMap<Int, MutableSet<Int>>()
        for (n in nodes.values) for (r in n.relations) {
            if (r.type in MAIN_RELATIONS && r.id in nodes) {
                adj.getOrPut(n.id) { mutableSetOf() } += r.id
                adj.getOrPut(r.id) { mutableSetOf() } += n.id
            }
        }
        val starts = members.filter { nodes[it]?.format in SEASON_FORMATS }.ifEmpty { members.toList() }
        val seen = mutableSetOf<Int>()
        val stack = ArrayDeque(starts)
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            if (seen.add(i)) adj[i]?.let { stack.addAll(it) }
        }
        return seen
    }

    private fun orderKey(n: FranchiseNode) = listOf(n.startYear ?: 9999, n.startMonth ?: 12, n.startDay ?: 31, n.id)

    private val listOrder = Comparator<List<Int>> { a, b ->
        a.zip(b).map { (x, y) -> x.compareTo(y) }.firstOrNull { it != 0 } ?: 0
    }
    private val dateOrder = Comparator<FranchiseNode> { a, b -> listOrder.compare(orderKey(a), orderKey(b)) }
    private val itemOrder = Comparator<FranchiseItem> { a, b -> listOrder.compare(a.order, b.order) }

    private fun stub(id: Int) = FranchiseNode(id, null, null, null, null, null, null, null, null, emptyList(), 0)
}
