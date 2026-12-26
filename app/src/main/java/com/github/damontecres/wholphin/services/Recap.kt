package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.model.BaseItem
import java.util.UUID

const val RECAP_LIMIT = 5

/** An episode for "Story so far". It has no position if its season or number is unknown. */
data class RecapEntry(
    val id: UUID,
    val season: Int?,
    val number: Int?,
    val title: String?,
    val overview: String?,
    val played: Boolean,
) {
    constructor(item: BaseItem) : this(
        id = item.id,
        season = item.data.parentIndexNumber,
        number = item.indexNumber,
        title = item.name,
        overview = item.data.overview,
        played = item.played,
    )
}

private val airedOrder = compareBy<RecapEntry>({ it.season }, { it.number })

/** Specials aren't part of the story's order */
private val RecapEntry.isRegular get() = season != null && season > 0 && number != null

/**
 * The last episodes before the focused one that the user has watched, in the order they aired.
 *
 * Nothing the user hasn't watched is included, since the focus can be on any episode.
 */
fun recapBefore(
    episodes: List<RecapEntry>,
    focusedEpisodeId: UUID,
    limit: Int = RECAP_LIMIT,
): List<RecapEntry> {
    val focused = episodes.firstOrNull { it.id == focusedEpisodeId && it.isRegular } ?: return emptyList()
    return episodes
        .filter { it.isRegular && it.played && !it.overview.isNullOrBlank() && airedOrder.compare(it, focused) < 0 }
        .sortedWith(airedOrder)
        .takeLast(limit)
}

/**
 * [recapBefore] for the episodes of a season, which only gets the previous season if this one doesn't have enough
 */
suspend fun recapBefore(
    season: List<BaseItem>,
    focusedEpisodeId: UUID,
    previousSeason: suspend () -> List<BaseItem>,
): List<RecapEntry> {
    val episodes = season.map(::RecapEntry)
    val recap = recapBefore(episodes, focusedEpisodeId)
    return if (recap.size < RECAP_LIMIT && episodes.any { it.id == focusedEpisodeId && it.isRegular }) {
        recapBefore(previousSeason().map(::RecapEntry) + episodes, focusedEpisodeId)
    } else {
        recap
    }
}
