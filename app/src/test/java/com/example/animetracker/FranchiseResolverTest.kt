package com.example.animetracker

import com.example.animetracker.data.franchise.FranchiseNode
import com.example.animetracker.data.franchise.FranchiseNode.Relation
import com.example.animetracker.data.franchise.FranchiseResolver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as the PC app's tests/test_franchise.py - both apps must group identically. */
class FranchiseResolverTest {
    private fun node(
        id: Int, fmt: String, title: String, year: Int, month: Int = 1,
        rel: List<Relation> = emptyList(), status: String = "FINISHED"
    ) = FranchiseNode(id, fmt, status, 12, null, title, year, month, 1, rel, Long.MAX_VALUE / 2)

    private fun r(type: String, id: Int, fmt: String) = Relation(type, id, fmt)

    private val graph: Map<Int, FranchiseNode> = buildMap {
        put(1, node(1, "TV", "Rock", 2019, rel = listOf(r("SEQUEL", 2, "TV"), r("CHARACTER", 99, "TV"), r("OTHER", 98, "MUSIC"))))
        put(2, node(2, "TV", "Rock: Wars", 2021, rel = listOf(r("PREQUEL", 1, "TV"), r("SEQUEL", 3, "MOVIE"))))
        put(3, node(3, "MOVIE", "Rock: The Movie", 2022, rel = listOf(r("PREQUEL", 2, "TV"), r("SEQUEL", 4, "TV"))))
        put(4, node(4, "TV", "Rock: New World", 2023, rel = listOf(r("PREQUEL", 3, "MOVIE"), r("SEQUEL", 5, "TV"))))
        put(5, node(5, "TV", "Rock: New World Part 2", 2023, 10, rel = listOf(r("PREQUEL", 4, "TV"), r("SEQUEL", 6, "TV"))))
        put(6, node(6, "TV", "Rock: Future", 2025, rel = listOf(r("PREQUEL", 5, "TV"), r("SEQUEL", 7, "TV"), r("SIDE_STORY", 8, "OVA"))))
        put(7, node(7, "TV", "Rock: Future Cour 2", 2027, rel = listOf(r("PREQUEL", 6, "TV")), status = "NOT_YET_RELEASED"))
        put(8, node(8, "OVA", "Rock: Extra", 2025, 6, rel = listOf(r("PARENT", 6, "TV"))))
        put(99, node(99, "TV", "Other Show", 2010, rel = listOf(r("CHARACTER", 1, "TV"))))
        put(50, node(50, "TV", "Pirates", 1999, rel = (0 until 20).map { r("SIDE_STORY", 51 + it, "MOVIE") }))
        for (k in 0 until 20) put(51 + k, node(51 + k, "MOVIE", "Pirates Film $k", 2000 + k, rel = listOf(r("PARENT", 50, "TV"))))
    }

    private fun crawled(list: List<Int>): Pair<MutableMap<Int, FranchiseNode>, Int> = runBlocking {
        val cache = mutableMapOf<Int, FranchiseNode>()
        var calls = 0
        FranchiseResolver.crawl(list, cache, now = 0) { ids -> calls++; ids.mapNotNull { graph[it] } }
        cache to calls
    }

    @Test
    fun `parts like the PC`() {
        val a = node(1, "TV", "X", 2019)
        val b = node(2, "TV", "X 2nd Season Part 1 & 2", 2021)
        assertEquals(mapOf(1 to (1 to null), 2 to (2 to null)), FranchiseResolver.numberSeasons(listOf(a, b)))
        assertEquals("Part 1 & 2", FranchiseResolver.partText(
            node(3, "TV", "Tensei Shitara Slime Datta Ken 4th Season Part 1 & 2", 2026), 1))
        assertEquals("Part 2", FranchiseResolver.partText(node(4, "TV", "Y Part 2", 2026), 2))
    }

    @Test
    fun `crawl follows the main line only, in few requests`() {
        val (cache, calls) = crawled(listOf(6, 8, 50, 55))
        assertTrue(cache.keys.containsAll(listOf(1, 2, 3, 4, 5, 6, 7)))
        assertFalse(99 in cache || 98 in cache)
        assertTrue("movies next to the main line are read (to suggest them)", 51 in cache && 3 in cache)
        assertTrue("requests: $calls", calls <= 8)
    }

    @Test
    fun `groups, season numbers and missing seasons`() {
        val list = listOf(6, 8, 50, 55)
        val groups = FranchiseResolver.group(list, crawled(list).first).associateBy { it.title }
        assertEquals(setOf("Rock", "Pirates"), groups.keys)
        val rock = groups.getValue("Rock")
        assertEquals(listOf("Season 4 · Part 1", "OVA (2025)"), rock.items.map { it.label })
        assertEquals(
            listOf("Season 1", "Season 2", "Season 3 · Part 1", "Season 3 · Part 2", "Season 4 · Part 2"),
            rock.missing.map { it.label }
        )
        assertEquals(listOf(1, 2, 4, 5), rock.earlierMissing.map { it.id })
        assertEquals(listOf(7), rock.nextMissing.map { it.id })
        assertEquals("NOT_YET_RELEASED", rock.nextMissing.single().status)
        assertEquals(listOf(3), rock.movies.map { it.id })
        assertEquals("Movie (2022)", rock.movies.single().label)
        val pirates = groups.getValue("Pirates")
        assertEquals(19, pirates.movies.size)
        assertFalse(55 in pirates.movies.map { it.id })
        assertEquals(listOf("TV series", "Movie (2004)"), pirates.items.map { it.label })
        assertTrue(pirates.missing.isEmpty())
    }

    @Test
    fun `names and parts`() {
        val jjk = node(1, "TV", "JUJUTSU KAISEN Season 3: The Culling Game Part 1", 2026)
        assertEquals("JUJUTSU KAISEN", FranchiseResolver.baseName(jjk))
        assertEquals(2, FranchiseResolver.partNumber(node(2, "TV", "Shimetsu Kaiyuu - Kouhen", 2026)))
    }
}
