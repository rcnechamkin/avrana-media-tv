package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.services.hilt.DefaultCoroutineScope
import com.github.damontecres.wholphin.ui.collectLatestIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** With fewer titles there is no telling what someone likes */
private const val MIN_WATCHED = 3

/** One episode may have been a try */
private const val MIN_EPISODES = 2

private const val MAX_CANDIDATES = 3_000
private const val MAX_FILMS = 100
private const val MAX_EPISODES = 500
private const val MAX_SERIES = 50

/** How many titles' worth of doubt there is about the genres of what was watched */
private const val DOUBT = 5.0

// Genre says a lot about which shows people like, and hardly anything about films
// (the Tastemaker study in the avrana repository, research/tastemaker/wave2/notes E and F)
private const val GENRE_IN_SHOWS = 1.5
private const val GENRE_IN_FILMS = 0.5

/** How much each point of the public rating counts */
private const val RATING = 0.35

/** The best match is this many times as likely as something average, and that as the worst: it's still a surprise */
private const val MAX_LEAN = 4.0

private const val SIMILAR = 0.6

private val MAX_AGE = 30.minutes
private val TIMEOUT = 6.seconds

data class TasteTitle(
    val id: UUID,
    val name: String?,
    val isSeries: Boolean,
    val genres: Set<String>,
    val rating: Float?,
)

/**
 * @param because the watched title that the pick is most like, if there is one
 */
data class TastePick(
    val id: UUID,
    val because: String?,
)

/**
 * A lean towards what somebody watches, for picking at random. There is no model and nothing is stored or sent anywhere.
 *
 * @param watched the films and shows that they have watched
 * @param unwatched what can be picked
 */
class Taste(
    private val watched: List<TasteTitle>,
    private val unwatched: List<TasteTitle>,
) {
    /** For each genre, how much more (or less) often it was watched than the library would explain. 0 is as often. */
    private val lean: Map<String, Double> =
        run {
            val all = watched + unwatched
            val inAll = all.flatMap { it.genres }.groupingBy { it }.eachCount()
            val inWatched = watched.flatMap { it.genres }.groupingBy { it }.eachCount()
            inAll.mapValues { (genre, count) ->
                val share = count.toDouble() / all.size
                ln(((inWatched[genre] ?: 0) + DOUBT * share) / ((watched.size + DOUBT) * share))
            }
        }

    private val averageRating = unwatched.mapNotNull { it.rating }.average().takeUnless { it.isNaN() } ?: 0.0

    private fun genreScore(title: TasteTitle): Double =
        title.genres
            .mapNotNull { lean[it] }
            .average()
            .takeUnless { it.isNaN() } ?: 0.0

    /** How likely it is to be picked, compared with other titles */
    fun weight(title: TasteTitle): Double {
        val genre = genreScore(title) * if (title.isSeries) GENRE_IN_SHOWS else GENRE_IN_FILMS
        val rating = title.rating?.let { (it - averageRating) * RATING } ?: 0.0
        return exp(genre + rating).coerceIn(1 / MAX_LEAN, MAX_LEAN)
    }

    fun pick(
        exclude: Set<UUID>,
        random: Random = Random,
    ): TastePick? {
        val titles = unwatched.filter { it.id !in exclude }
        if (titles.isEmpty()) return null
        val weights = titles.map { weight(it) }
        var left = random.nextDouble() * weights.sum()
        val index = weights.indexOfFirst { weight -> (left - weight).also { left = it } < 0 }
        val title = titles[if (index < 0) titles.lastIndex else index]
        return TastePick(title.id, because(title))
    }

    /** Only if that is true: the genres are about the same, and they are ones that are watched more than others */
    fun because(title: TasteTitle): String? {
        if (genreScore(title) <= 0) return null
        return watched
            .filter { it.name != null && (it.genres intersect title.genres).size >= 2 }
            .map { it to (it.genres intersect title.genres).size.toDouble() / (it.genres union title.genres).size }
            .filter { (_, similarity) -> similarity >= SIMILAR }
            // The first of a kind is the one that was watched last, and the same kind goes first
            .maxWithOrNull(compareBy({ (_, similarity) -> similarity }, { (other, _) -> other.isSeries == title.isSeries }))
            ?.first
            ?.name
    }
}

/**
 * Avrana: what the signed-in user has watched, for picking something they may like
 */
@Singleton
class TasteService
    @Inject
    constructor(
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        @param:DefaultCoroutineScope private val scope: CoroutineScope,
    ) {
        private class Loaded(
            val userId: UUID,
            val taste: Taste?,
            val atNanos: Long = System.nanoTime(),
        ) {
            val isFresh get() = System.nanoTime() - atNanos < MAX_AGE.inWholeNanoseconds
        }

        @Volatile
        private var loaded: Loaded? = null
        private var loading: Pair<UUID, Deferred<Taste?>>? = null

        init {
            serverRepository.current
                .map { it?.user?.id }
                .distinctUntilChanged()
                .collectLatestIn(scope) { userId -> if (loaded?.userId != userId) loaded = null }
        }

        /**
         * @return null if too little was watched, there is nothing (else) to pick or the server doesn't answer in time
         */
        suspend fun pick(
            userId: UUID,
            exclude: Set<UUID>,
        ): TastePick? =
            taste(userId)?.pick(exclude)

        private suspend fun taste(userId: UUID): Taste? {
            loaded?.takeIf { it.userId == userId && it.isFresh }?.let { return it.taste }
            // It goes on if this gives up waiting, so that a slow server has the answer for the next pick
            return withTimeoutOrNull(TIMEOUT) { loadOnce(userId).await() }
        }

        private fun loadOnce(userId: UUID): Deferred<Taste?> =
            synchronized(this) {
                loading?.takeIf { (user, job) -> user == userId && job.isActive }?.second
                    ?: scope
                        .async {
                            try {
                                load(userId).also {
                                    // The user may have been switched while waiting for the server
                                    if (serverRepository.currentUser?.id == userId) loaded = Loaded(userId, it)
                                }
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (ex: Exception) {
                                Timber.w(ex, "Error finding out what the user likes")
                                null
                            }
                        }.also { loading = userId to it }
            }

        private suspend fun load(userId: UUID): Taste? =
            coroutineScope {
                val unwatched =
                    async {
                        items(userId, listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES), ItemFilter.IS_UNPLAYED, MAX_CANDIDATES)
                    }
                val films = async { items(userId, listOf(BaseItemKind.MOVIE), ItemFilter.IS_PLAYED, MAX_FILMS) }
                val episodes = items(userId, listOf(BaseItemKind.EPISODE), ItemFilter.IS_PLAYED, MAX_EPISODES)
                val seriesIds =
                    episodes
                        .mapNotNull { it.seriesId }
                        .groupingBy { it }
                        .eachCount()
                        .filterValues { it >= MIN_EPISODES }
                        .keys
                        .take(MAX_SERIES)
                val series =
                    if (seriesIds.isEmpty()) {
                        emptyList()
                    } else {
                        val byId =
                            api.libraryApi
                                .getItems(
                                    GetItemsRequest(
                                        userId = userId,
                                        ids = seriesIds,
                                        fields = listOf(ItemFields.GENRES),
                                        enableUserData = false,
                                    ),
                                ).content.items
                                .associateBy { it.id }
                        seriesIds.mapNotNull { byId[it] }
                    }
                val watched = films.await() + series
                if (watched.size < MIN_WATCHED) return@coroutineScope null
                // Nobody needs a tip about a show that they're in the middle of
                val started = episodes.mapNotNull { it.seriesId }.toSet()
                Taste(
                    watched = watched.map { it.toTitle() },
                    unwatched = unwatched.await().filter { it.id !in started }.map { it.toTitle() },
                )
            }

        private suspend fun items(
            userId: UUID,
            kinds: List<BaseItemKind>,
            filter: ItemFilter,
            limit: Int,
        ): List<BaseItemDto> =
            api.libraryApi
                .getItems(
                    GetItemsRequest(
                        userId = userId,
                        recursive = true,
                        includeItemTypes = kinds,
                        filters = listOf(filter),
                        collapseBoxSetItems = false,
                        sortBy = listOf(ItemSortBy.DATE_PLAYED),
                        sortOrder = listOf(SortOrder.DESCENDING),
                        fields = if (kinds == listOf(BaseItemKind.EPISODE)) emptyList() else listOf(ItemFields.GENRES),
                        enableImages = false,
                        // Counting the unwatched episodes of every show is work for the server
                        enableUserData = false,
                        enableTotalRecordCount = false,
                        limit = limit,
                    ),
                ).content.items
    }

/** TMDB has "Science Fiction" and "Fantasy" for films but "Sci-Fi & Fantasy" for shows, so make them the same */
internal fun sharedGenres(genre: String): List<String> =
    genre
        .lowercase()
        .replace("science fiction", "sci-fi")
        .split("&")
        .map { it.trim() }
        .filter { it.isNotEmpty() }

private fun BaseItemDto.toTitle() =
    TasteTitle(
        id = id,
        name = name,
        isSeries = type == BaseItemKind.SERIES,
        genres = genres.orEmpty().flatMap { sharedGenres(it) }.toSet(),
        rating = communityRating,
    )
