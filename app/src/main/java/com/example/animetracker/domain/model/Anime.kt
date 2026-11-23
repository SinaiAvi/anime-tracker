package com.example.animetracker.domain.model

data class Anime(
    val id: Int = 0, // Primary key for local database representation
    val aniListId: Int,
    val titleRomaji: String,
    val titleEnglish: String? = null,
    val alternativeTitles: List<String> = emptyList(),
    val description: String? = null,
    val coverImageUrl: String? = null,
    val bannerImageUrl: String? = null,
    val episodes: Int? = null,
    val watchedEpisodes: Int = 0,
    val watchStatus: WatchStatus? = null,
    val seasonYear: Int? = null,
    val season: String? = null,
    val averageScore: Int? = null,
    val relationType: String? = null,
    val groupId: String? = null,
    val customGroupId: String? = null,
    val groupTitle: String? = null,
    val seasonIndex: Int? = null,
    val watchUrl: String? = null,
    val watchLinkConfidence: Double? = null,
    val episodeUrl: String? = null,
    val format: String? = null,
    /** AniList list-entry id when synced (null = not on the user's AniList list). */
    val remoteEntryId: Int? = null
) {
    val displayTitle: String
        get() = titleEnglish ?: titleRomaji

    val progressText: String
        get() = "$watchedEpisodes / ${episodes ?: "?"}"

    /** On the user's list: has a status or at least one watched episode. */
    val isTracked: Boolean
        get() = watchStatus != null || watchedEpisodes > 0

    val isCompleted: Boolean
        get() = episodes != null && watchedEpisodes >= episodes

    fun getSeasonLabel(): String {
        val title = displayTitle
        val gTitle = groupTitle
        
        if (!gTitle.isNullOrBlank()) {
            val regex = Regex(Regex.escape(gTitle), RegexOption.IGNORE_CASE)
            var remaining = regex.replace(title, "").trim()
            
            // Clean up leading/trailing separators
            while (remaining.isNotEmpty() && (remaining.startsWith("-") || remaining.startsWith(":") || remaining.startsWith(",") || remaining.startsWith("—") || remaining.startsWith("_") || remaining.startsWith("~") || remaining.startsWith("/") || remaining.startsWith("\\"))) {
                remaining = remaining.substring(1).trim()
            }
            while (remaining.isNotEmpty() && (remaining.endsWith("-") || remaining.endsWith(":") || remaining.endsWith(",") || remaining.endsWith("—") || remaining.endsWith("_") || remaining.endsWith("~") || remaining.endsWith("/") || remaining.endsWith("\\"))) {
                remaining = remaining.dropLast(1).trim()
            }
            
            if (remaining.isNotEmpty()) {
                return remaining.replaceFirstChar { it.uppercase() }
            }
        }
        
        val formatUpper = format?.uppercase()
        if (formatUpper == "MOVIE") {
            return "Movie" + (seasonYear?.let { " ($it)" } ?: "")
        }
        if (formatUpper == "OVA") {
            return "OVA" + (seasonYear?.let { " ($it)" } ?: "")
        }
        if (formatUpper == "SPECIAL") {
            return "Special" + (seasonYear?.let { " ($it)" } ?: "")
        }
        if (formatUpper == "ONA") {
            val lowerTitle = title.lowercase()
            if (lowerTitle.contains("movie")) return "Movie" + (seasonYear?.let { " ($it)" } ?: "")
            if (lowerTitle.contains("ova")) return "OVA" + (seasonYear?.let { " ($it)" } ?: "")
            if (lowerTitle.contains("special")) return "Special" + (seasonYear?.let { " ($it)" } ?: "")
        }
 
        val lower = title.lowercase()
 
        val seasonPartCourRegex = Regex("(?:season|s)\\s*(\\d+)\\s*(?:part|cour)\\s*(\\d+)")
        val spMatch = seasonPartCourRegex.find(lower)
        if (spMatch != null) {
            val s = spMatch.groupValues[1]
            val p = spMatch.groupValues[2]
            return "Season $s Part $p"
        }
 
        val seasonRegex = Regex("(?:season|s)\\s*(\\d+)")
        val sMatch = seasonRegex.find(lower)
        if (sMatch != null) {
            val s = sMatch.groupValues[1]
            val partRegex = Regex("(?:part|cour)\\s*(\\d+)")
            val pMatch = partRegex.find(lower)
            if (pMatch != null) {
                return "Season $s Part ${pMatch.groupValues[1]}"
            }
            return "Season $s"
        }
 
        val ordinalSeasonRegex = Regex("(\\d+)(?:st|nd|rd|th)\\s*season")
        val osMatch = ordinalSeasonRegex.find(lower)
        if (osMatch != null) {
            val s = osMatch.groupValues[1]
            val partRegex = Regex("(?:part|cour)\\s*(\\d+)")
            val pMatch = partRegex.find(lower)
            if (pMatch != null) {
                return "Season $s Part ${pMatch.groupValues[1]}"
            }
            return "Season $s"
        }
 
        val partRegexOnly = Regex("(?:part|cour)\\s*(\\d+)")
        val pMatchOnly = partRegexOnly.find(lower)
        if (pMatchOnly != null) {
            return "Part ${pMatchOnly.groupValues[1]}"
        }
 
        if (lower.contains("final season")) {
            val partRegex = Regex("(?:part|cour)\\s*(\\d+)")
            val pMatch = partRegex.find(lower)
            if (pMatch != null) {
                return "Final Season Part ${pMatch.groupValues[1]}"
            }
            return "Final Season"
        }
 
        if (lower.contains("movie")) return "Movie"
        if (lower.contains("ova")) return "OVA"
        if (lower.contains("special")) return "Special"
 
        if (lower.contains(Regex("\\bii\\b"))) return "Season 2"
        if (lower.contains(Regex("\\biii\\b"))) return "Season 3"
        if (lower.contains(Regex("\\biv\\b"))) return "Season 4"
        if (lower.contains(Regex("\\bv\\b"))) return "Season 5"
 
        if (seasonIndex != null && seasonIndex > 1) {
            return "Season $seasonIndex"
        }
 
        return "Season 1"
    }
}
