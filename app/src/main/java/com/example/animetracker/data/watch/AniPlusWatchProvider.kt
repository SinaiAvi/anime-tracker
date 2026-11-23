package com.example.animetracker.data.watch

import com.example.animetracker.domain.model.Anime
import java.net.URLEncoder

class AniPlusWatchProvider : WatchProvider {

    override suspend fun searchAnime(title: String, year: Int?, season: String?): List<WatchSearchResult> {
        val results = mutableListOf<WatchSearchResult>()

        val lower = title.lowercase()
        // 1. Exact high-confidence mapping if known
        if (lower.contains("demon slayer") && !lower.contains("season 2") && !lower.contains("season 3") && !lower.contains("season 4") && !lower.contains("hashira") && !lower.contains("entertainment") && !lower.contains("swordsmith") && !lower.contains("mugen")) {
            results.add(
                WatchSearchResult(
                    title = "Demon Slayer: Kimetsu no Yaiba (Season 1)",
                    url = "https://aniplus.co/anime/154",
                    year = 2019,
                    confidence = 0.95,
                    providerName = "AniPlus"
                )
            )
        }

        // 2. Add verified Hebrew Translated Search results from our curated registry
        val hebrewRegistryTitles = getHebrewTitlesFromRegistry(title)
        for (hebQuery in hebrewRegistryTitles) {
            val hebEncoded = try {
                URLEncoder.encode(hebQuery, "UTF-8")
            } catch (e: Exception) {
                hebQuery.replace(" ", "+")
            }
            results.add(
                WatchSearchResult(
                    title = "חפש \"$hebQuery\" באניפלוס",
                    url = "https://aniplus.co/animePage?q=$hebEncoded",
                    year = year,
                    confidence = 0.95, // High confidence for verified translations
                    providerName = "AniPlus (עברית - רשמי)"
                )
            )
        }

        // 3. Add phonetic search option only if the title is short and is sensible for transliteration
        if (hebrewRegistryTitles.isEmpty()) {
            val transliterated = transliterateToHebrew(title)
            if (transliterated.isNotBlank() && isTransliterationSensible(title)) {
                val transEncoded = try {
                    URLEncoder.encode(transliterated, "UTF-8")
                } catch (e: Exception) {
                    transliterated.replace(" ", "+")
                }
                results.add(
                    WatchSearchResult(
                        title = "חפש פונטית באניפלוס: \"$transliterated\"",
                        url = "https://aniplus.co/animePage?q=$transEncoded",
                        year = year,
                        confidence = 0.65, // Lower confidence to prevent auto-resolving bad matches
                        providerName = "AniPlus (תעתיק משוער)"
                    )
                )
            }
        }

        // 4. Always provide a cleaned short English title search as the primary reliable query
        val shortTitle = getCleanEnglishSearchTitle(title)
        val encodedShort = try {
            URLEncoder.encode(shortTitle, "UTF-8")
        } catch (e: Exception) {
            shortTitle.replace(" ", "+")
        }

        results.add(
            WatchSearchResult(
                title = "חפש באנגלית באניפלוס (מקוצר): \"$shortTitle\"",
                url = "https://aniplus.co/animePage?q=$encodedShort",
                year = year,
                confidence = 0.90, // Higher confidence because AniPlus searches match short terms much better
                providerName = "AniPlus (שם קצר)"
            )
        )

        // 5. Add full original English title as fallback only if it differs from the short one
        if (shortTitle != title) {
            val encodedFull = try {
                URLEncoder.encode(title, "UTF-8")
            } catch (e: Exception) {
                title.replace(" ", "+")
            }
            results.add(
                WatchSearchResult(
                    title = "חפש באנגלית באניפלוס (שם מלא): \"$title\"",
                    url = "https://aniplus.co/animePage?q=$encodedFull",
                    year = year,
                    confidence = 0.75, // Lower confidence due to potential index miss on AniPlus
                    providerName = "AniPlus (שם מלא)"
                )
            )
        }

        return results
    }

    override suspend fun findBestMatch(anime: Anime): WatchSearchResult? {
        val title = anime.titleEnglish ?: anime.titleRomaji
        val candidates = searchAnime(title, anime.seasonYear, anime.season)
        return candidates.firstOrNull()
    }

    companion object {
        private val translationMap = mapOf(
            "liar game" to listOf("משחק השקר"),
            "farming life in another world" to listOf("חיי חקלאות בעולם אחר", "חיים חקלאיים בעולם אחר"),
            "demon slayer" to listOf("קוטל השדים"),
            "kimetsu no yaiba" to listOf("קוטל השדים", "קימטסו נו יאיבה"),
            "jujutsu kaisen" to listOf("ג'וג'וטסו קאיזן"),
            "solo leveling" to listOf("סולו לבלינג", "עליית מדרגה סולו"),
            "attack on titan" to listOf("מתקפת הטיטאנים", "שינגקי נו קיוג'ין"),
            "shingeki no kyojin" to listOf("מתקפת הטיטאנים", "שינגקי נו קיוג'ין"),
            "my hero academia" to listOf("אקדמיית הגיבורים שלי", "בוקו נו הירו"),
            "boku no hero academia" to listOf("אקדמיית הגיבורים שלי", "בוקו נו הירו"),
            "frieren" to listOf("פרירן", "פרירן מעבר לקצה המסע"),
            "oshi no ko" to listOf("אושי נו קו", "כוכב האהבה שלי"),
            "re:zero" to listOf("ריי זירו", "ריי:זירו", "להתחיל חיים בעולם אחר"),
            "re zero" to listOf("ריי זירו", "ריי:זירו", "להתחיל חיים בעולם אחר"),
            "one piece" to listOf("וואן פיס"),
            "naruto" to listOf("נארוטו"),
            "boruto" to listOf("בורוטו"),
            "bleach" to listOf("בליץ'"),
            "hunter x hunter" to listOf("האנטר האנטר", "האנטר X האנטר"),
            "fullmetal alchemist" to listOf("אלכימאי המתכת"),
            "chainsaw man" to listOf("איש המסור", "צ'יינסו מן"),
            "death note" to listOf("מחברת המוות"),
            "sword art online" to listOf("סורד ארט אונליין", "אומנות החרב אונליין"),
            "spy x family" to listOf("ספיי משפחה", "ספיי X משפחה"),
            "kaiju no. 8" to listOf("קאייג'ו מספר 8", "קאייג'ו 8"),
            "kaiju no 8" to listOf("קאייג'ו מספר 8", "קאייג'ו 8"),
            "blue lock" to listOf("בלו לוק", "נעל כחולה"),
            "cyberpunk" to listOf("סייברפאנק"),
            "one punch man" to listOf("וואן פאנץ' מן"),
            "mob psycho" to listOf("מוב פסיכו"),
            "tokyo ghoul" to listOf("טוקיו גול"),
            "vinland saga" to listOf("וינלנד סאגה", "וינלנד"),
            "hell's paradise" to listOf("גן עדן של גיהנום", "גיהנום של גן עדן"),
            "dr. stone" to listOf("דוקטור סטון", "ד'ר סטון"),
            "dr stone" to listOf("דוקטור סטון", "ד'ר סטון"),
            "black clover" to listOf("תלתן שחור", "בלאק קלובר"),
            "haikyu" to listOf("הייקיו"),
            "haikyuu" to listOf("הייקיו"),
            "jojo" to listOf("ג'וג'ו"),
            "jojo's bizarre adventure" to listOf("ההרפתקה המוזרה של ג'וג'ו"),
            "your name" to listOf("השם שלך"),
            "spirited away" to listOf("המסע המופלא"),
            "steins;gate" to listOf("שטיינס גייט"),
            "code geass" to listOf("קוד גיאס"),
            "violet evergarden" to listOf("ויולט אברגרדן"),
            "neon genesis evangelion" to listOf("נאון ג'נסיס אוונגליון", "אוונגליון"),
            "classroom of the elite" to listOf("כיתת העילית"),
            "kaguya-sama" to listOf("קאגויה סאמה"),
            "mushoku tensei" to listOf("מושוקו טנסיי"),
            "the eminence in shadow" to listOf("גדולתו בצללים", "האמיננס בצל"),
            "welcome to demon school" to listOf("ברוכים הבאים לבית ספר לשדים"),
            "black butler" to listOf("המשרת השחור"),
            "seven deadly sins" to listOf("שבעת חטאי המוות"),
            "your lie in april" to listOf("השקר שלך באפריל"),
            "another" to listOf("אחר", "אנאדר"),
            "blue exorcist" to listOf("מגרש השדים הכחול"),
            "fairy tail" to listOf("פיירי טייל"),
            "saint seiya" to listOf("סיינט סייה"),
            "gintama" to listOf("גינטאמה"),
            "kill la kill" to listOf("קיל לה קיל"),
            "guilty crown" to listOf("כתר האשמה"),
            "high school dxd" to listOf("הייסקול די אקס די"),
            "noragami" to listOf("נוראגאמי"),
            "angel beats" to listOf("אנג'ל ביטס"),
            "toradora" to listOf("טוראדורה"),
            "charlotte" to listOf("שארלוט"),
            "erased" to listOf("נמחק"),
            "darling in the franxx" to listOf("דארלינג אין דה פראנקס"),
            "clannad" to listOf("קלאנאד"),
            "akame ga kill" to listOf("אקאמה גה קיל"),
            "rascal does not dream" to listOf("פרחח לא חולם על נערת ארנבת"),
            "bunny girl senpai" to listOf("נערת הארנבת"),
            "the apothecary diaries" to listOf("יומני המרקחת", "יומנה של רוקחת"),
            "shangri-la frontier" to listOf("שאנגרי לה פרונטיר"),
            "dandadan" to listOf("דאנדאדאן"),
            "wind breaker" to listOf("ווינד ברייקר"),
            "gushing over magical girls" to listOf("משתגעת על ילדות קסם"),
            "delicious in dungeon" to listOf("טעים במבוך"),
            "ranma" to listOf("ראנמה"),
            "tower of god" to listOf("מגדל האל", "מגדל האלוהים"),
            "that time i got reincarnated as a slime" to listOf("הפעם ההיא שהתגלגלתי כסליים", "באותו זמן שהתגלגלתי כסליים"),
            "slime datta ken" to listOf("הפעם ההיא שהתגלגלתי כסליים")
        )

        fun getHebrewTitlesFromRegistry(englishTitle: String): List<String> {
            val lowerClean = englishTitle.lowercase()
                .replace(Regex("[^a-z0-9\\s:\\-';]"), "")
                .trim()
            val results = mutableListOf<String>()
            
            // Check direct mapping or substring matches
            for ((engKey, hebList) in translationMap) {
                if (lowerClean == engKey || lowerClean.contains(engKey)) {
                    results.addAll(hebList)
                }
            }
            
            return results.distinct()
        }

        fun isTransliterationSensible(title: String): Boolean {
            val lower = title.lowercase()
            val badWordsForTransliteration = listOf(
                "game", "life", "world", "farming", "love", "school", 
                "classroom", "rising", "shield", "sword", "art", "online",
                "legend", "adventure", "story", "another", "starting", "reincarnated",
                "journey", "magical", "girl", "boy", "lord", "king", "princess"
            )
            // If the title contains multi-word English concepts, raw phonetics would be awkward gibberish
            return !badWordsForTransliteration.any { lower.contains(it) }
        }

        fun transliterateToHebrew(english: String): String {
            val clean = english.lowercase()
                .replace("season", "")
                .replace("part", "")
                .replace("cour", "")
                .replace("starting life in another world", "")
                .replace(Regex("[^a-z\\s]"), "")
                .trim()
            
            val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val resultWords = words.map { word ->
                var index = 0
                val sb = StringBuilder()
                
                while (index < word.length) {
                    val remaining = word.substring(index)
                    when {
                        remaining.startsWith("sch") -> { sb.append("ש"); index += 3 }
                        remaining.startsWith("chr") -> { sb.append("כר"); index += 3 }
                        remaining.startsWith("sh") -> { sb.append("ש"); index += 2 }
                        remaining.startsWith("ch") -> { sb.append("צ'"); index += 2 }
                        remaining.startsWith("ts") -> { sb.append("צ"); index += 2 }
                        remaining.startsWith("th") -> { sb.append("ת"); index += 2 }
                        remaining.startsWith("ph") -> { sb.append("פ"); index += 2 }
                        remaining.startsWith("kh") -> { sb.append("ח"); index += 2 }
                        remaining.startsWith("gh") -> { sb.append("ג"); index += 2 }
                        remaining.startsWith("tz") -> { sb.append("צ"); index += 2 }
                        remaining.startsWith("oo") -> { sb.append("ו"); index += 2 }
                        remaining.startsWith("ee") -> { sb.append("י"); index += 2 }
                        remaining.startsWith("ea") -> { sb.append("י"); index += 2 }
                        remaining.startsWith("ou") -> { sb.append("ו"); index += 2 }
                        remaining.startsWith("ai") -> { sb.append("אי"); index += 2 }
                        remaining.startsWith("ei") -> { sb.append("יי"); index += 2 }
                        else -> {
                            val char = word[index]
                            when (char) {
                                'b' -> sb.append("ב")
                                'c' -> sb.append(if (index + 1 < word.length && (word[index+1] == 'e' || word[index+1] == 'i' || word[index+1] == 'y')) "ס" else "ק")
                                'd' -> sb.append("ד")
                                'f' -> sb.append("פ")
                                'g' -> sb.append("ג")
                                'h' -> sb.append("ה")
                                'j' -> sb.append("ג'")
                                'k' -> sb.append("ק")
                                'l' -> sb.append("ל")
                                'm' -> sb.append("מ")
                                'n' -> sb.append("נ")
                                'p' -> sb.append("פ")
                                'q' -> sb.append("ק")
                                'r' -> sb.append("ר")
                                's' -> sb.append("ס")
                                't' -> sb.append("ט")
                                'v' -> sb.append("ו")
                                'w' -> sb.append("ו")
                                'x' -> sb.append("קס")
                                'z' -> sb.append("ז")
                                'a' -> if (index == 0) sb.append("א")
                                'e' -> if (index == 0) sb.append("א")
                                'i' -> if (index == 0) sb.append("אי") else sb.append("י")
                                'o' -> if (index == 0) sb.append("או") else sb.append("ו")
                                'u' -> if (index == 0) sb.append("או") else sb.append("ו")
                                'y' -> sb.append("י")
                            }
                            index += 1
                        }
                    }
                }
                
                var transliterated = sb.toString()
                if (transliterated.isNotEmpty()) {
                    val lastChar = transliterated.last()
                    val beforeLast = transliterated.substring(0, transliterated.length - 1)
                    transliterated = when (lastChar) {
                        'מ' -> beforeLast + "ם"
                        'נ' -> beforeLast + "ן"
                        'צ' -> beforeLast + "ץ"
                        'פ' -> beforeLast + "ף"
                        'כ' -> beforeLast + "ך"
                        else -> transliterated
                    }
                }
                transliterated
            }
            
            return resultWords.joinToString(" ")
        }

        data class ShowMapping(
            val aniListId: Int,
            val animeId: Int? = null,
            val baseEpisodeId: Int? = null,
            val customQuery: String? = null
        )

        private val showRegistry = listOf(
            ShowMapping(101922, 154, 3538), // Demon Slayer Season 1
            ShowMapping(21699, null, 15978, "re:zero season 3"), // Re:Zero Season 3
            ShowMapping(108630, null, null, "re:zero season 2"),
            ShowMapping(21355, null, null, "re:zero"),
            ShowMapping(166873, null, null, "demon slayer hashira training"),
            ShowMapping(156822, null, null, "demon slayer swordsmith village"),
            ShowMapping(148444, null, null, "demon slayer entertainment district"),
            ShowMapping(151807, null, null, "solo leveling"),
            ShowMapping(113415, null, null, "jujutsu kaisen"),
            ShowMapping(142549, null, null, "jujutsu kaisen season 2"),
            ShowMapping(163132, null, null, "frieren"),
            ShowMapping(160010, null, null, "oshi no ko season 2"),
            ShowMapping(150075, null, null, "oshi no ko"),
            ShowMapping(170053, null, null, "kaiju no 8")
        )

        fun getCleanEnglishSearchTitle(title: String): String {
            // 1. Remove text inside parentheses
            var cleaned = title.replace(Regex("\\([^)]*\\)"), "")
            
            // 2. Split by first colon or dash, keeping "re:zero" as special exception
            val lower = cleaned.lowercase()
            if (!lower.contains("re:zero") && !lower.contains("re-zero")) {
                if (cleaned.contains(":")) {
                    cleaned = cleaned.split(":").first()
                } else if (cleaned.contains(" - ")) {
                    cleaned = cleaned.split(" - ").first()
                }
            }
            
            // 3. Remove season, part, arc, cour, final, movie, etc. keywords
            cleaned = cleaned.replace(Regex("(?i)\\b(season|part|cour|vostfr|arc|capitel|chapter|2nd|3rd|4th|5th|6th|7th|8th|s\\d+|final)\\b"), "")
            
            // 4. Clean trailing/leading spaces and punctuation
            cleaned = cleaned.replace(Regex("\\s+"), " ")
                .trim()
                .trimEnd { it == '-' || it == '_' || it == ':' || it == ' ' || it == ',' }
                
            return if (cleaned.isBlank()) title else cleaned
        }

        fun getAutoShowLink(anime: Anime): String? {
            val registered = showRegistry.find { it.aniListId == anime.aniListId }
            if (registered != null) {
                if (registered.animeId != null) {
                    return "https://aniplus.co/anime/${registered.animeId}"
                }
                if (registered.customQuery != null) {
                    val q = try {
                        URLEncoder.encode(registered.customQuery, "UTF-8")
                    } catch (e: Exception) {
                        registered.customQuery.replace(" ", "+")
                    }
                    return "https://aniplus.co/animePage?q=$q"
                }
            }
            
            val title = anime.titleEnglish ?: anime.titleRomaji
            val hebrewRegistry = getHebrewTitlesFromRegistry(title)
            val qText = hebrewRegistry.firstOrNull() ?: getCleanEnglishSearchTitle(title)
            val q = try {
                URLEncoder.encode(qText, "UTF-8")
            } catch (e: Exception) {
                qText.replace(" ", "+")
            }
            return "https://aniplus.co/animePage?q=$q"
        }

        fun getAutoEpisodeLink(anime: Anime, episode: Int): String? {
            val registered = showRegistry.find { it.aniListId == anime.aniListId }
            if (registered != null && registered.baseEpisodeId != null && episode > 0) {
                return "https://aniplus.co/episode/${registered.baseEpisodeId + episode - 1}"
            }
            
            val title = anime.titleEnglish ?: anime.titleRomaji
            val lower = title.lowercase()
            if ((lower.contains("re:zero") || lower.contains("re-zero")) && (lower.contains("season 3") || lower.contains("3rd season"))) {
                if (episode > 0) {
                    return "https://aniplus.co/episode/${15978 + episode - 1}"
                }
            }
            
            return null
        }
    }
}
