package com.github.damontecres.wholphin.ui.discover

import android.content.Context
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.CachedDiscoverRow
import com.github.damontecres.wholphin.services.DiscoverCache
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SeerrServerRepository
import com.github.damontecres.wholphin.services.SeerrService
import com.github.damontecres.wholphin.ui.cards.DiscoverItemCard
import com.github.damontecres.wholphin.ui.components.ErrorMessage
import com.github.damontecres.wholphin.ui.components.LoadingPage
import com.github.damontecres.wholphin.ui.detail.CardGrid
import com.github.damontecres.wholphin.ui.detail.CardGridItem
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.tryRequestFocus
import com.github.damontecres.wholphin.util.DataLoadingState
import com.github.damontecres.wholphin.util.WholphinDispatchers
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

private const val REQUESTS_LIMIT = 40

/** What fits on the screen without scrolling */
private const val PREFETCH_POSTERS = 18

/** The name of the page in [DiscoverCache] */
private const val REQUESTS_ROW = "REQUESTS"

@HiltViewModel
class SeerrRequestsViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val serverRepository: ServerRepository,
        private val seerrServerRepository: SeerrServerRepository,
        private val seerrService: SeerrService,
        private val discoverCache: DiscoverCache,
        val navigationManager: NavigationManager,
        private val backdropService: BackdropService,
    ) : ViewModel() {
        val state = MutableStateFlow(SeerrRequestsState.EMPTY)

        /** Whose requests are shown */
        private var shownUserId: UUID? = null

        init {
            viewModelScope.launchIO {
                backdropService.clearBackdrop()
            }
            seerrServerRepository.connection
                .onEach { load() }
                .launchIn(viewModelScope)
        }

        /** Avrana: show the requests as they were last time right away, then replace them with the server's answer */
        private suspend fun load() {
            val userId = serverRepository.currentUser?.id
            if (userId == null || userId != shownUserId || state.value.requests !is DataLoadingState.Success) {
                state.update { it.copy(requests = DataLoadingState.Loading) }
            }
            shownUserId = userId
            val cached = userId?.let { discoverCache.get(it, REQUESTS_ROW) }?.toRequests().orEmpty()
            if (cached.isNotEmpty() && state.value.requests !is DataLoadingState.Success) {
                state.update { it.copy(requests = DataLoadingState.Success(cached)) }
            }
            try {
                val results = fetch(cached.associateBy { it.requestId })
                state.update { it.copy(requests = DataLoadingState.Success(results)) }
                if (userId != null) {
                    discoverCache.put(
                        userId,
                        REQUESTS_ROW,
                        CachedDiscoverRow(items = results.map { it.item }, requestIds = results.map { it.requestId }),
                    )
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.e(ex, "Error fetching requests")
                if (state.value.requests !is DataLoadingState.Success) {
                    state.update { it.copy(requests = DataLoadingState.Error(ex)) }
                }
            }
        }

        private suspend fun fetch(cached: Map<Int, RequestGridItem>): List<RequestGridItem> =
            coroutineScope {
                val semaphore = Semaphore(3)
                seerrService.api.requestApi
                    .requestGet(take = REQUESTS_LIMIT)
                    .results
                    .orEmpty()
                    .mapIndexedNotNull { index, request ->
                        val tmdbId = request.media?.tmdbId
                        if (tmdbId == null) {
                            Timber.v("No TMDB ID for request %s", request.id)
                            return@mapIndexedNotNull null
                        }
                        async(WholphinDispatchers.IO) {
                            try {
                                semaphore
                                    .withPermit { fetchItem(request.type, tmdbId) }
                                    ?.let { RequestGridItem(request.id, it) }
                                    // Without waiting for the others, which takes longer than the picture
                                    ?.also { if (index < PREFETCH_POSTERS) context.prefetchImages(listOf(it.item.posterUrl)) }
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (ex: Exception) {
                                // One title that can't be loaded shouldn't hide all the others
                                Timber.w(ex, "Error fetching request %s", request.id)
                                cached[request.id]
                            }
                        }
                    }.awaitAll()
                    .filterNotNull()
            }

        private suspend fun fetchItem(
            type: String?,
            tmdbId: Int,
        ): DiscoverItem? =
            when (SeerrItemType.fromString(type)) {
                SeerrItemType.MOVIE -> {
                    seerrService.createDiscoverItem(seerrService.api.moviesApi.movieMovieIdGet(movieId = tmdbId))
                }

                SeerrItemType.TV -> {
                    seerrService.createDiscoverItem(seerrService.api.tvApi.tvTvIdGet(tvId = tmdbId))
                }

                SeerrItemType.PERSON,
                SeerrItemType.UNKNOWN,
                -> {
                    null
                }
            }

        fun updateBackdrop(item: DiscoverItem?) {
            viewModelScope.launchIO {
                if (item != null) {
                    backdropService.submit("discover_${item.id}", item.backDropUrl)
                }
            }
        }
    }

data class SeerrRequestsState(
    val requests: DataLoadingState<List<RequestGridItem>>,
) {
    companion object {
        val EMPTY = SeerrRequestsState(DataLoadingState.Pending)
    }
}

data class RequestGridItem(
    val requestId: Int,
    val item: DiscoverItem,
) : CardGridItem {
    override val gridId: String = requestId.toString()
    override val playable: Boolean = false
    override val sortName: String = item.sortName
}

private fun CachedDiscoverRow.toRequests(): List<RequestGridItem> = requestIds.zip(items, ::RequestGridItem)

@Composable
fun SeerrRequestsPage(
    focusRequesterOnEmpty: FocusRequester?,
    positionCallback: (columns: Int, position: Int) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SeerrRequestsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState(SeerrRequestsState.EMPTY)
    val columns = 6

    when (val state = state.requests) {
        is DataLoadingState.Error -> {
            ErrorMessage(state.message, state.exception, modifier.focusable())
        }

        DataLoadingState.Loading,
        DataLoadingState.Pending,
        -> {
            LoadingPage(modifier.focusable())
        }

        is DataLoadingState.Success<List<RequestGridItem>> -> {
            val focusRequester = remember { FocusRequester() }
            var position by remember { mutableIntStateOf(0) }
            var hasFocus by remember { mutableStateOf(false) }
            // Before the focused card is removed, which takes the focus away
            val hadFocus = remember(state.data.size) { hasFocus }
            // The grid can't focus another card once its focused one is gone, so that takes a new grid
            var generation by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) {
                if (state.data.isNotEmpty()) {
                    focusRequester.tryRequestFocus()
                } else {
                    focusRequesterOnEmpty?.tryRequestFocus()
                }
            }
            LaunchedEffect(state.data.size) {
                if (state.data.isEmpty()) {
                    if (hadFocus) focusRequesterOnEmpty?.tryRequestFocus()
                } else if (position > state.data.lastIndex) {
                    position = state.data.lastIndex
                    generation++
                }
            }
            LaunchedEffect(generation) {
                if (generation > 0 && hadFocus) focusRequester.tryRequestFocus()
            }
            Column(modifier = modifier.onFocusChanged { hasFocus = it.hasFocus }) {
//                Text(
//                    text = stringResource(R.string.request),
//                    style = MaterialTheme.typography.displaySmall,
//                    color = MaterialTheme.colorScheme.onBackground,
//                    textAlign = TextAlign.Center,
//                    modifier = Modifier.fillMaxWidth(),
//                )
                if (state.data.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_results),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    key(generation) {
                        CardGrid(
                            initialPosition = remember { position },
                            pager = state.data,
                            onClickItem = { index: Int, item: RequestGridItem ->
                                viewModel.navigationManager.navigateTo(Destination.DiscoveredItem(item.item))
                            },
                            onLongClickItem = { index: Int, item: RequestGridItem ->
                            },
                            onClickPlay = { _, item ->
                            },
                            letterPosition = { c: Char -> 0 },
                            gridFocusRequester = focusRequester,
                            showJumpButtons = false,
                            showLetterButtons = false,
                            spacing = 16.dp,
                            cardContent = @Composable { (item, index, onClick, onLongClick, widthPx, mod) ->
                                DiscoverItemCard(
                                    item = item?.item,
                                    onClick = onClick,
                                    onLongClick = onLongClick,
                                    showOverlay = true,
                                    modifier = mod,
                                )
                            },
                            columns = columns,
                            positionCallback = { columns, newPosition ->
                                position = newPosition
                                positionCallback(columns, newPosition)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}
