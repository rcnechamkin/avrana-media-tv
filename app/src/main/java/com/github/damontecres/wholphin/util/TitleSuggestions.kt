package com.github.damontecres.wholphin.util

import java.text.Normalizer
import java.util.Locale

/** A film or show whose name can be suggested while typing a search */
data class KnownTitle(
    val name: String,
    val inLibrary: Boolean,
) {
    /** Folding is the slow part, so it is done once per title rather than on every key press */
    val folded: String = TitleSuggestions.fold(name)
}

/**
 * Avrana: guesses which title is being typed, from the first letters on and allowing for typing mistakes.
 *
 * Pure and offline, so that suggestions keep up with the keyboard; the server's answers are only more titles to
 * choose from.
 */
object TitleSuggestions {
    const val LIMIT = 8

    /** Library titles come first, but a well known title that isn't in the library must still show up */
    private const val MIN_OTHER = 3

    private const val SAME = 0
    private const val STARTS_WITH = SAME + 1
    private const val WORD_STARTS_WITH = STARTS_WITH + 1
    private const val SPACING_DIFFERS = WORD_STARTS_WITH + 1
    private const val MISSPELLED = SPACING_DIFFERS

    private val accents = Regex("\\p{Mn}+")
    private val apostrophes = Regex("['’‘`]")
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val articles = listOf("the ", "a ", "an ")

    /** Lower case without accents or punctuation, so "spider man" finds "Spider-Man" and "amelie" finds "Amélie" */
    fun fold(text: String): String =
        Normalizer
            .normalize(text, Normalizer.Form.NFD)
            .replace(accents, "")
            .lowercase(Locale.ROOT)
            .replace(apostrophes, "")
            .replace("&", " and ")
            .replace(separators, " ")
            .trim()

    /**
     * @param titles best known first: the order decides between equally good matches
     */
    fun suggest(
        query: String,
        titles: Sequence<KnownTitle>,
        limit: Int = LIMIT,
    ): List<KnownTitle> {
        val q = fold(query)
        if (q.isEmpty()) return emptyList()

        val matches =
            titles
                .mapNotNull { title -> score(title.folded, q)?.let { title to it } }
                .sortedWith(compareBy({ it.second }, { !it.first.inLibrary }))
                // Remakes and the library's copy of a title that was also found online
                .distinctBy { it.first.folded }
                .toList()

        val others = matches.filterNot { it.first.inLibrary }
        val library = matches.filter { it.first.inLibrary }
        val libraryCount = minOf(library.size, limit - minOf(MIN_OTHER, others.size))
        val chosen = (library.take(libraryCount) + others.take(limit - libraryCount)).toSet()
        return matches.filter { it in chosen }.map { it.first }
    }

    /** Lower is better, null is no match */
    private fun score(
        title: String,
        query: String,
    ): Int? {
        if (title.isEmpty()) return null
        val withoutArticle = articles.firstOrNull { title.startsWith(it) }?.let { title.removePrefix(it) }
        return when {
            title == query || withoutArticle == query -> {
                SAME
            }

            title.startsWith(query) || withoutArticle?.startsWith(query) == true -> {
                STARTS_WITH
            }

            title.contains(" $query") -> {
                WORD_STARTS_WITH
            }

            query.length >= 3 && title.replace(" ", "").startsWith(query.replace(" ", "")) -> {
                SPACING_DIFFERS
            }

            else -> {
                val allowed = allowedMistakes(query.length)
                if (allowed == 0) return null
                val mistakes =
                    minOf(
                        prefixDistance(title, query, allowed),
                        withoutArticle?.let { prefixDistance(it, query, allowed) } ?: Int.MAX_VALUE,
                    )
                if (mistakes <= allowed) MISSPELLED + mistakes else null
            }
        }
    }

    /** Short searches match too much already */
    private fun allowedMistakes(length: Int) =
        when {
            length < 4 -> 0
            length < 8 -> 1
            else -> 2
        }

    /**
     * How many letters have to be added, dropped, changed or swapped to turn [query] into the start of [title].
     * Gives up once over [max].
     */
    internal fun prefixDistance(
        title: String,
        query: String,
        max: Int,
    ): Int {
        // Almost nobody mistypes the first letter, and checking it skips most of the work
        if (title.isEmpty() || title[0] != query[0]) return Int.MAX_VALUE
        val target = title.take(query.length + max)
        var beforePrevious = IntArray(target.length + 1)
        var previous = IntArray(target.length + 1) { it }
        var current = IntArray(target.length + 1)
        for (i in 1..query.length) {
            current[0] = i
            var best = i
            for (j in 1..target.length) {
                val same = query[i - 1] == target[j - 1]
                var cost = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + if (same) 0 else 1)
                if (i > 1 && j > 1 && query[i - 1] == target[j - 2] && query[i - 2] == target[j - 1]) {
                    cost = minOf(cost, beforePrevious[j - 2] + 1)
                }
                current[j] = cost
                best = minOf(best, cost)
            }
            if (best > max) return Int.MAX_VALUE
            val spare = beforePrevious
            beforePrevious = previous
            previous = current
            current = spare
        }
        return previous.min()
    }
}
