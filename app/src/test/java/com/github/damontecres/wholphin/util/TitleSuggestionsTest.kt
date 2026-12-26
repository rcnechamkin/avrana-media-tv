package com.github.damontecres.wholphin.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleSuggestionsTest {
    private fun library(vararg names: String) = names.map { KnownTitle(it, true) }

    private fun online(vararg names: String) = names.map { KnownTitle(it, false) }

    private fun suggest(
        query: String,
        titles: List<KnownTitle>,
    ) = TitleSuggestions.suggest(query, titles.asSequence()).map { it.name }

    @Test
    fun `completes a title from its first letters`() {
        val titles = library("Stranger Things", "The Strain", "Doctor Strange", "Heat")
        assertEquals(listOf("Stranger Things", "The Strain", "Doctor Strange"), suggest("stra", titles))
        assertEquals(listOf("Stranger Things"), suggest("stranger t", titles))
    }

    @Test
    fun `suggests titles that are not in the library`() {
        val titles = library("Dune") + online("Dune: Part Two", "Dungeons & Dragons")
        assertEquals(listOf("Dune", "Dune: Part Two", "Dungeons & Dragons"), suggest("dun", titles))
    }

    @Test
    fun `a full library match leaves room for titles that are not in it`() {
        val titles = library(*Array(20) { "Star $it" }) + online("Star Wars", "Star Trek", "Stardust", "Star Dogs")
        val result = TitleSuggestions.suggest("star", titles.asSequence())
        assertEquals(TitleSuggestions.LIMIT, result.size)
        assertEquals(3, result.count { !it.inLibrary })
    }

    @Test
    fun `the library's copy wins over the same title found online`() {
        val result = TitleSuggestions.suggest("amel", (online("Amelie") + library("Amélie")).asSequence())
        assertEquals(library("Amélie"), result)
    }

    @Test
    fun `ignores accents, punctuation, articles and spacing`() {
        val titles = library("Spider-Man", "Amélie", "The Office", "Schitt's Creek", "Fast & Furious", "WALL·E")
        assertEquals(listOf("Spider-Man"), suggest("spider man", titles))
        assertEquals(listOf("Spider-Man"), suggest("spiderm", titles))
        assertEquals(listOf("Amélie"), suggest("amelie", titles))
        assertEquals(listOf("The Office"), suggest("offi", titles))
        assertEquals(listOf("Schitt's Creek"), suggest("schitts", titles))
        assertEquals(listOf("Fast & Furious"), suggest("fast and", titles))
        assertEquals(listOf("WALL·E"), suggest("walle", titles))
    }

    @Test
    fun `forgives typing mistakes, but not in short searches`() {
        val titles = library("Stranger Things", "Oppenheimer", "Breaking Bad", "Heat")
        assertEquals(listOf("Stranger Things"), suggest("strnger", titles))
        assertEquals(listOf("Stranger Things"), suggest("stragner", titles))
        assertEquals(listOf("Oppenheimer"), suggest("openheimer", titles))
        assertEquals(listOf("Breaking Bad"), suggest("braeking", titles))
        assertTrue(suggest("hxa", titles).isEmpty())
        assertTrue(suggest("zebra", titles).isEmpty())
    }

    @Test
    fun `an exact title comes before longer ones and a mistake comes last`() {
        assertEquals(listOf("It", "Italian Job"), suggest("it", library("Italian Job", "It")))
        assertEquals(listOf("Dune: Part Two", "Duke"), suggest("dune", library("Duke", "Dune: Part Two")))
    }

    @Test
    fun `nothing for an empty search, and other alphabets work`() {
        assertTrue(suggest("  ", library("Heat")).isEmpty())
        assertTrue(suggest("!?", library("Heat")).isEmpty())
        assertEquals(listOf("千と千尋の神隠し"), suggest("千と", library("千と千尋の神隠し", "Heat")))
    }

    @Test
    fun `keeps up with the keyboard on a large library`() {
        val titles = List(20_000) { KnownTitle("The Sample Title Number $it of Many", true) }
        TitleSuggestions.suggest("sample", titles.asSequence())
        val start = System.nanoTime()
        TitleSuggestions.suggest("smaple title", titles.asSequence())
        // Generous, so that it only fails if the matching becomes slow in kind
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
    }
}
