package com.github.damontecres.wholphin.util

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.api.seerr.model.MovieResult
import com.github.damontecres.wholphin.api.seerr.model.TvResult
import com.github.damontecres.wholphin.data.filter.DiscoverFilter
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.services.SeerrApi
import com.github.damontecres.wholphin.services.SeerrSearchResult
import com.github.damontecres.wholphin.ui.discover.discoverGenreTitle
import com.github.damontecres.wholphin.ui.util.ResStringProvider
import com.github.damontecres.wholphin.ui.util.StringProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Predicate

/**
 * Fetches data from Seerr using the given [DiscoverRequestHandler]
 *
 * Unlike [RequestPager], this class keeps all results in memory to allow for de-duping and filtering
 *
 * Avrana: a page can hold far fewer titles than [pageSize], because the server's house rules (and the
 * blocklist) drop some after TMDB has counted them. So the server's total can't be used as the size, and an
 * index says nothing about which page it is on. Instead the size is what has been loaded plus a few loading
 * cards (null) while there is more, and pages are fetched until the wanted index is really there.
 */
class DiscoverRequestList<T>(
    private val api: SeerrApi,
    private val requestHandler: DiscoverRequestHandler<T>,
    private val transform: suspend (T) -> DiscoverItem,
    private val scope: CoroutineScope,
    private val hideBlocklistedItems: Boolean,
    private val pageSize: Int = SEERR_PAGE_SIZE,
) : AbstractList<DiscoverItem?>(),
    BlockingList<DiscoverItem?> {
    private val mutex = Mutex()
    private val items = mutableStateListOf<DiscoverItem>()
    private val itemKeys = mutableSetOf<Pair<SeerrItemType, Int>>()
    private var hasMore by mutableStateOf(true)

    private var pagesFetched = 0
    private var emptyPages = 0

    private val wantedIndex = AtomicInteger(-1)
    private val fetching = AtomicBoolean(false)

    override val size: Int
        get() = items.size + if (hasMore) LOADING_ITEMS else 0

    suspend fun init(initialPosition: Int = 0): DiscoverRequestList<T> {
        fetchUntil { initialPosition }
        return this
    }

    override operator fun get(index: Int): DiscoverItem? {
        if (index < 0) throw IndexOutOfBoundsException("$index of $size")
        // Null past the end too: the loading cards disappear once everything is loaded
        val item = items.getOrNull(index)
        if (item == null && hasMore) request(index)
        return item
    }

    /** Fetch in the background until [index] is loaded. Only one fetch runs, it picks up later requests. */
    private fun request(index: Int) {
        wantedIndex.accumulateAndGet(index, ::maxOf)
        if (!fetching.compareAndSet(false, true)) return
        scope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
            try {
                var attempt = 1
                while (hasMore && items.size <= wantedIndex.get()) {
                    try {
                        fetchUntil { wantedIndex.get() }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.w(ex, "Error fetching more, attempt %s", attempt)
                        if (attempt++ >= MAX_ATTEMPTS) {
                            // Don't leave cards loading forever
                            hasMore = false
                        } else {
                            delay(RETRY_DELAY_MS)
                        }
                    }
                }
            } finally {
                fetching.set(false)
            }
            // Asked for between the last check and letting go
            if (hasMore && items.size <= wantedIndex.get()) request(wantedIndex.get())
        }
    }

    private suspend fun fetchUntil(index: () -> Int) =
        mutex.withLock {
            while (hasMore && items.size <= index()) {
                // The first page alone, so there is something to show as soon as possible
                val pages = if (pagesFetched == 0) 1 else PARALLEL_PAGES
                coroutineScope {
                    (pagesFetched + 1..pagesFetched + pages)
                        .map { page -> async { requestHandler.execute(api, page) } }
                        .forEach { if (hasMore) addPage(it.await()) else it.cancel() }
                }
            }
        }

    private suspend fun addPage(page: QueryResult<T>) {
        val newItems =
            page.items
                .map { transform.invoke(it) }
                .filter { !hideBlocklistedItems || it.availability != SeerrAvailability.BLOCKLISTED }
                .filter { itemKeys.add(it.type to it.id) }
        items.addAll(newItems)
        pagesFetched++
        emptyPages = if (newItems.isEmpty()) emptyPages + 1 else 0
        Timber.v("Page %s: %s of %s kept", pagesFetched, newItems.size, pageSize)
        if (pagesFetched * pageSize >= (page.totalCount ?: 0) ||
            pagesFetched >= MAX_PAGES ||
            emptyPages >= MAX_EMPTY_PAGES
        ) {
            hasMore = false
        }
    }

    override suspend fun getBlocking(index: Int): DiscoverItem? {
        if (index < 0) throw IndexOutOfBoundsException("$index of $size")
        fetchUntil { index }
        return items.getOrNull(index)
    }

    override suspend fun indexOfBlocking(predicate: Predicate<DiscoverItem?>): Int {
        var index = 0
        while (true) {
            val item = getBlocking(index) ?: return -1
            if (predicate.test(item)) return index
            index++
        }
    }

    companion object {
        /** Loading cards shown after the loaded ones: two rows of the grid */
        const val LOADING_ITEMS = 12
        private const val PARALLEL_PAGES = 3

        /** TMDB doesn't serve pages past this */
        private const val MAX_PAGES = 500

        /** Give up when the server's rules drop everything on this many pages in a row */
        private const val MAX_EMPTY_PAGES = 10
        private const val MAX_ATTEMPTS = 3
        private const val RETRY_DELAY_MS = 2_000L
    }
}

const val SEERR_PAGE_SIZE = 20

enum class DiscoverRequestType(
    @param:StringRes val stringRes: Int,
) {
    DISCOVER_TV(R.string.discover_tv),
    DISCOVER_MOVIES(R.string.discover_movies),
    TRENDING(R.string.trending),
    UPCOMING_TV(R.string.upcoming_tv),
    UPCOMING_MOVIES(R.string.upcoming_movies),
    UNKNOWN(R.string.unknown),
}

@Serializable
sealed interface DiscoverPagerType {
    val title: StringProvider

    @Serializable
    data class RequestType(
        val type: DiscoverRequestType,
    ) : DiscoverPagerType {
        override val title: StringProvider = ResStringProvider(type.stringRes)
    }

    @Serializable
    data class Genre(
        val genreId: Int,
        val name: String,
        val type: SeerrItemType,
    ) : DiscoverPagerType {
        override val title: StringProvider = discoverGenreTitle(name, type)
    }
}

/**
 * Specifies how a [RequestPager] should prepare and execute API calls
 */
interface DiscoverRequestHandler<T> {
    suspend fun execute(
        api: SeerrApi,
        pageNumber: Int,
    ): QueryResult<T>
}

class DiscoverTvRequestHandler(
    val filter: DiscoverFilter = DiscoverFilter(),
) : DiscoverRequestHandler<TvResult> {
    override suspend fun execute(
        api: SeerrApi,
        pageNumber: Int,
    ): QueryResult<TvResult> =
        filter.discoverTv(api.api.searchApi, pageNumber).let {
            QueryResult(it.results.orEmpty(), it.totalResults ?: 0)
        }
}

class DiscoverMovieRequestHandler(
    val filter: DiscoverFilter = DiscoverFilter(),
) : DiscoverRequestHandler<MovieResult> {
    override suspend fun execute(
        api: SeerrApi,
        pageNumber: Int,
    ): QueryResult<MovieResult> =
        filter.discoverMovies(api.api.searchApi, pageNumber).let {
            QueryResult(it.results.orEmpty(), it.totalResults ?: 0)
        }
}

val TrendingRequestHandler =
    object : DiscoverRequestHandler<SeerrSearchResult> {
        override suspend fun execute(
            api: SeerrApi,
            pageNumber: Int,
        ): QueryResult<SeerrSearchResult> =
            api.api.searchApi.discoverTrendingGet(page = pageNumber).let {
                QueryResult(it.results.orEmpty(), it.totalResults ?: 0)
            }
    }

val UpcomingTvRequestHandler =
    object : DiscoverRequestHandler<TvResult> {
        override suspend fun execute(
            api: SeerrApi,
            pageNumber: Int,
        ): QueryResult<TvResult> =
            api.api.searchApi.discoverTvUpcomingGet(page = pageNumber).let {
                QueryResult(it.results.orEmpty(), it.totalResults ?: 0)
            }
    }

val UpcomingMovieRequestHandler =
    object : DiscoverRequestHandler<MovieResult> {
        override suspend fun execute(
            api: SeerrApi,
            pageNumber: Int,
        ): QueryResult<MovieResult> =
            api.api.searchApi.discoverMoviesUpcomingGet(page = pageNumber).let {
                QueryResult(it.results.orEmpty(), it.totalResults ?: 0)
            }
    }
