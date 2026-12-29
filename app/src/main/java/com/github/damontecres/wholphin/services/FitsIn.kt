package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.ui.timeRemaining
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.jellyfin.sdk.model.extensions.ticks
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.DurationUnit

/** The choices for how much time there is, in minutes */
val FITS_IN_MINUTES = listOf(20, 40, 60, 90)

private const val PAGE_SIZE = 200
private const val MAX_FILMS = 2_000

/** For each of continue watching and next up */
private const val MAX_STARTED = 100

/** Which of two equally long items comes first, and which one stays if an item is listed twice */
enum class CandidateKind {
    RESUME,
    NEXT_UP,
    FILM,
}

/**
 * @param minutes how long it takes to watch the rest of the item, or null if unknown
 */
data class Candidate(
    val id: UUID,
    val minutes: Int?,
    val kind: CandidateKind,
)

/**
 * The candidates that can be watched within the minutes, starting with the one that uses them best
 */
fun fitsIn(
    candidates: List<Candidate>,
    minutes: Int,
): List<Candidate> =
    candidates
        .sortedBy { it.kind }
        .distinctBy { it.id }
        .filter { it.minutes != null && it.minutes <= minutes }
        // Keeps the order by kind for equally long ones
        .sortedByDescending { it.minutes }

/** Everything that may fit, to be filtered by [fitsIn] */
class FitsInLibrary(
    private val candidates: List<Candidate>,
    private val items: Map<UUID, BaseItem>,
) {
    fun fitsIn(minutes: Int): List<BaseItem> = fitsIn(candidates, minutes).mapNotNull { items[it.id] }
}

/**
 * Avrana: finds what can be watched in a limited time. The server can't filter by runtime, so this does.
 */
@Singleton
class FitsInService
    @Inject
    constructor(
        private val api: ApiClient,
        private val latestNextUpService: LatestNextUpService,
        private val userPreferencesService: UserPreferencesService,
    ) {
        /**
         * Load the films that the user has started and the unwatched ones that aren't longer than the longest choice, or
         * the episodes that they have started and the next ones
         */
        suspend fun load(
            userId: UUID,
            series: Boolean,
        ): FitsInLibrary =
            coroutineScope {
                val resume = async { latestNextUpService.getResume(userId, MAX_STARTED, true) }
                val nextUp =
                    async {
                        if (!series) return@async emptyList()
                        val prefs = userPreferencesService.getCurrent().appPreferences.homePagePreferences
                        latestNextUpService.getNextUp(
                            userId = userId,
                            limit = MAX_STARTED,
                            enableRewatching = prefs.enableRewatchingNextUp,
                            enableResumable = false,
                            maxDays = prefs.maxDaysNextUp,
                        )
                    }
                val films = async { if (series) emptyList() else getFilms(userId) }
                val all =
                    resume.await().filter { (it.type == BaseItemKind.EPISODE) == series }.map { it to CandidateKind.RESUME } +
                        nextUp.await().map { it to CandidateKind.NEXT_UP } +
                        films.await().map { it to CandidateKind.FILM }
                FitsInLibrary(
                    candidates = all.map { (item, kind) -> Candidate(item.id, item.minutesFor(kind), kind) },
                    items = all.asReversed().associate { (item, _) -> item.id to item },
                )
            }

        private suspend fun getFilms(userId: UUID): List<BaseItem> {
            val longest = FITS_IN_MINUTES.max()
            val films = mutableListOf<BaseItem>()
            while (films.size < MAX_FILMS) {
                val page =
                    api.libraryApi
                        .getItems(
                            GetItemsRequest(
                                userId = userId,
                                recursive = true,
                                includeItemTypes = listOf(BaseItemKind.MOVIE),
                                filters = listOf(ItemFilter.IS_UNPLAYED),
                                collapseBoxSetItems = false,
                                // The name keeps equally long films in the same order on every page
                                sortBy = listOf(ItemSortBy.RUNTIME, ItemSortBy.SORT_NAME),
                                sortOrder = listOf(SortOrder.ASCENDING),
                                fields = emptyList(),
                                imageTypeLimit = 1,
                                startIndex = films.size,
                                limit = PAGE_SIZE,
                                enableTotalRecordCount = false,
                            ),
                        ).content.items
                films += page.map { BaseItem(it) }
                val last = films.lastOrNull()?.minutesFor(CandidateKind.FILM)
                if (page.size < PAGE_SIZE || (last != null && last > longest)) break
            }
            return films
        }
    }

private fun BaseItem.minutesFor(kind: CandidateKind): Int? {
    val time = if (kind == CandidateKind.RESUME) data.timeRemaining else data.runTimeTicks?.ticks
    // Rounded up, so that it really fits
    return time?.takeIf { it > Duration.ZERO }?.let { ceil(it.toDouble(DurationUnit.MINUTES)).toInt() }
}
