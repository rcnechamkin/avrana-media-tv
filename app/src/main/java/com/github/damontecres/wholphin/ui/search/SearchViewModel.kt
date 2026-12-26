package com.github.damontecres.wholphin.ui.search

import android.content.Context
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.datastore.core.DataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.updateSearchPreferences
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import com.github.damontecres.wholphin.services.KeyValueService
import com.github.damontecres.wholphin.services.LiveTvService
import com.github.damontecres.wholphin.services.MediaManagementService
import com.github.damontecres.wholphin.services.NavDrawerService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SearchSuggestionService
import com.github.damontecres.wholphin.services.SeerrService
import com.github.damontecres.wholphin.services.ServerReportService
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.services.deleteItem
import com.github.damontecres.wholphin.ui.ProgramItemFields
import com.github.damontecres.wholphin.ui.SlimItemFields
import com.github.damontecres.wholphin.ui.components.ContextMenuProvider
import com.github.damontecres.wholphin.ui.components.VoiceInputManager
import com.github.damontecres.wholphin.ui.components.baseItemKinds
import com.github.damontecres.wholphin.ui.data.RowColumn
import com.github.damontecres.wholphin.ui.detail.livetv.ProgramDialogState
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.ui.toBaseItems
import com.github.damontecres.wholphin.util.DataLoadingState
import com.github.damontecres.wholphin.util.ExceptionHandler
import com.github.damontecres.wholphin.util.SearchRelevance
import com.github.damontecres.wholphin.util.TitleSuggestions
import com.github.damontecres.wholphin.util.WholphinDispatchers
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.artistApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.personApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class SearchViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        val api: ApiClient,
        val navigationManager: NavigationManager,
        val appPreferences: DataStore<AppPreferences>,
        private val seerrService: SeerrService,
        val voiceInputManager: VoiceInputManager,
        val userPreferencesService: UserPreferencesService,
        private val serverRepository: ServerRepository,
        private val favoriteWatchManager: FavoriteWatchManager,
        private val mediaManagementService: MediaManagementService,
        private val serverReportService: ServerReportService,
        private val liveTvService: LiveTvService,
        private val keyValueService: KeyValueService,
        private val navDrawerService: NavDrawerService,
        private val suggestionService: SearchSuggestionService,
    ) : ViewModel(),
        ContextMenuProvider {
        val seerrActive =
            seerrService.active.stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = false,
            )

        private val _state = MutableStateFlow(SearchState())
        val state: StateFlow<SearchState> = _state
        val position = MutableStateFlow(RowColumn(0, 0))

        private var currentQuery: String? = null
        private var searchJob: Job? = null
        private var combinedMode = false

        private val _programDialogState = MutableStateFlow(ProgramDialogState())
        val programDialogState: StateFlow<ProgramDialogState> = _programDialogState

        private val _suggestions = MutableStateFlow(SearchSuggestions())
        val suggestions: StateFlow<SearchSuggestions> = _suggestions
        private var typedQuery: String = ""
        private var suggestJob: Job? = null

        private var userLibraryTypes: Set<BaseItemKind> = emptySet()

        init {
            init()
        }

        private fun init() {
            viewModelScope.launchDefault {
                userLibraryTypes =
                    navDrawerService.state.value.allLibraries
                        .flatMap { it.collectionType.baseItemKinds }
                        .toSet()

                val excludedSearchableTypes =
                    serverRepository.currentUser?.id?.let { userId ->
                        try {
                            keyValueService
                                .get<List<BaseItemKind>>(
                                    userId,
                                    EXCLUDED_SEARCHABLE_TYPES_KEY,
                                    emptyList(),
                                ).firstOrNull()
                        } catch (ex: Exception) {
                            Timber.e(ex, "Error occurred fetching excluded search types")
                            emptyList()
                        }
                    } ?: emptyList()
                val discoverEnabled =
                    serverRepository.currentUser?.id?.let { userId ->
                        try {
                            keyValueService
                                .get(
                                    userId,
                                    INCLUDE_DISCOVER_KEY,
                                    true,
                                ).firstOrNull()
                        } catch (ex: Exception) {
                            Timber.e(ex, "Error occurred fetching excluded search types")
                            true
                        }
                    } ?: true
                val searchableTypes = determineSearchableTypes(excludedSearchableTypes)
                val possibleSearchableTypes = determineSearchableTypes(emptyList())
                _state.update {
                    it.copy(
                        discoverEnabled = discoverEnabled,
                        includedSearchableTypes = searchableTypes,
                        possibleSearchableTypes = possibleSearchableTypes,
                        excludedSearchableTypes = excludedSearchableTypes,
                        results =
                            SnapshotStateMap<BaseItemKind, SearchResult>().apply {
                                searchableTypes.forEach { put(it, SearchResult.NoQuery) }
                            },
                    )
                }
            }
        }

        private fun determineSearchableTypes(excludedSearchableTypes: List<BaseItemKind>): List<BaseItemKind> {
            val tvAccess = serverRepository.currentUserDto?.tvAccess == true
            val searchableTypes =
                allSearchableTypes.filter {
                    val excluded = excludedSearchableTypes.contains(it)
                    // Only include if there's a relevant, accessible library
                    val hasLibrary = userLibraryTypes.contains(it)
                    when (it) {
                        // No library type for person
                        BaseItemKind.PERSON -> !excluded

                        // Remove live tv search if user doesn't have access
                        BaseItemKind.TV_CHANNEL,
                        BaseItemKind.LIVE_TV_PROGRAM,
                        BaseItemKind.TV_PROGRAM,
                        BaseItemKind.PROGRAM,
                        -> tvAccess && !excluded

                        else -> hasLibrary && !excluded
                    }
                }
            return searchableTypes
        }

        /** Avrana: updates the suggestions for what has been typed so far, without waiting for the server */
        fun updateSuggestions(query: String) {
            typedQuery = query
            suggestJob?.cancel()
            suggestJob =
                viewModelScope.launchDefault {
                    val updated =
                        if (query.isBlank()) {
                            SearchSuggestions(recent = suggestionService.recentSearches().first())
                        } else {
                            SearchSuggestions(
                                titles = suggestionService.suggest(query, includeOnline = state.value.discoverEnabled),
                            )
                        }
                    ensureActive()
                    _suggestions.value = updated
                }
        }

        fun rememberSearch(query: String) {
            viewModelScope.launchIO { suggestionService.addRecentSearch(query) }
        }

        fun clearRecentSearches() {
            viewModelScope.launchIO {
                suggestionService.clearRecentSearches()
                if (typedQuery.isBlank()) _suggestions.value = SearchSuggestions()
            }
        }

        /**
         * @param committed the user asked for exactly this, by voice, a suggestion or the search key. Otherwise they are
         * probably still typing, so the previous results stay up until the new ones replace them.
         */
        fun search(
            query: String?,
            combined: Boolean = false,
            force: Boolean = false,
            committed: Boolean = false,
        ) {
            val stillSearching = searchJob?.isActive == true
            if (currentQuery == query && combinedMode == combined && !force && !(committed && stillSearching)) {
                return
            }
            currentQuery = query
            combinedMode = combined
            // Otherwise a slow answer to an older query could replace the newer results
            searchJob?.cancel()
            val job = SupervisorJob(viewModelScope.coroutineContext.job)
            searchJob = job
            val scope = CoroutineScope(viewModelScope.coroutineContext + job)
            if (query.isNotNullOrBlank()) {
                fun SearchResult?.whileSearching() = this?.takeIf { !committed && it.hasItems } ?: SearchResult.Searching
                _state.update { old ->
                    old.copy(
                        results =
                            SnapshotStateMap<BaseItemKind, SearchResult>().apply {
                                old.includedSearchableTypes.forEach {
                                    put(it, old.results[it].whileSearching())
                                }
                            },
                        combinedResults = old.combinedResults.whileSearching(),
                        seerrResults = if (committed) SearchResult.NoQuery else old.seerrResults,
                        similar = old.similar.takeIf { !committed },
                    )
                }
                if (combined) {
                    scope.searchCombined(query)
                } else {
                    state.value.includedSearchableTypes.forEach { type ->
                        scope.searchType(query, type)
                    }
                }
                scope.searchSeerr(query)
                // So that it stops being active once everything above has finished
                job.complete()
            } else {
                _state.update {
                    it.copy(
                        results =
                            SnapshotStateMap<BaseItemKind, SearchResult>().apply {
                                it.includedSearchableTypes.forEach {
                                    put(it, SearchResult.NoQuery)
                                }
                            },
                        combinedResults = SearchResult.NoQuery,
                        seerrResults = SearchResult.NoQuery,
                        similar = null,
                    )
                }
            }
        }

        private fun CoroutineScope.searchType(
            query: String,
            type: BaseItemKind,
        ) {
            launchIO {
                try {
                    val items: List<BaseItem> =
                        when (type) {
                            BaseItemKind.LIVE_TV_PROGRAM -> {
                                val request =
                                    GetItemsRequest(
                                        searchTerm = query,
                                        recursive = true,
                                        includeItemTypes = listOf(type),
                                        fields = ProgramItemFields,
                                        limit = SEARCH_LIMIT,
                                        enableTotalRecordCount = false,
                                    )
                                api.libraryApi.getItems(request).toBaseItems(api, false)
                            }

                            BaseItemKind.MUSIC_ARTIST -> {
                                api.artistApi
                                    .getArtists(
                                        searchTerm = query,
                                        fields = SlimItemFields,
                                        limit = SEARCH_LIMIT,
                                        enableTotalRecordCount = false,
                                    ).toBaseItems(api, false)
                            }

                            BaseItemKind.PERSON -> {
                                api.personApi
                                    .getPersons(
                                        searchTerm = query,
                                        fields = SlimItemFields,
                                        limit = SEARCH_LIMIT,
                                    ).toBaseItems(api, false)
                            }

                            else -> {
                                val request =
                                    GetItemsRequest(
                                        searchTerm = query,
                                        recursive = true,
                                        includeItemTypes = listOf(type),
                                        fields = SlimItemFields,
                                        limit = SEARCH_LIMIT,
                                        enableTotalRecordCount = false,
                                    )
                                api.libraryApi.getItems(request).toBaseItems(api, false)
                            }
                        }
                    val sorted =
                        items.sortedWith(
                            compareBy<BaseItem> { SearchRelevance.score(it, query) },
                        )
                    // An older search must not write over the newer one's results
                    ensureActive()
                    Timber.v("Search finished for %s, %s results", type, sorted.size)
                    _state.value.results[type] = SearchResult.Success(sorted)
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Exception searching for $type")
                    _state.value.results[type] = SearchResult.Error(ex)
                }
            }
        }

        private fun CoroutineScope.searchCombined(query: String) {
            launch(ExceptionHandler() + WholphinDispatchers.IO) {
                try {
                    Timber.v("Starting searchCombined")
                    val request =
                        GetItemsRequest(
                            searchTerm = query,
                            recursive = true,
                            includeItemTypes = state.value.includedSearchableTypes,
                            fields = SlimItemFields,
                            limit = SEARCH_LIMIT,
                        )

                    val result = api.libraryApi.getItems(request).content
                    val items =
                        result.items.map {
                            BaseItem(it, false)
                        }
                    val sorted =
                        items.sortedWith(
                            compareBy<BaseItem> { SearchRelevance.score(it, query) },
                        )
                    ensureActive()
                    Timber.v("searchCombined complete %s results", sorted.size)
                    _state.update { it.copy(combinedResults = SearchResult.Success(sorted)) }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Exception in combined search")
                    _state.update { it.copy(combinedResults = SearchResult.Error(ex)) }
                }
            }
        }

        fun setCombinedResults(enabled: Boolean) {
            viewModelScope.launchIO {
                appPreferences.updateData {
                    it.updateSearchPreferences {
                        combinedSearchResults = enabled
                    }
                }
            }
        }

        fun setVoiceSearchButtonVisible(visible: Boolean) {
            viewModelScope.launchIO {
                appPreferences.updateData {
                    it.updateSearchPreferences {
                        showVoiceSearchButton = visible
                    }
                }
            }
        }

        private fun CoroutineScope.searchSeerr(query: String) {
            launchIO {
                if (seerrActive.first() && state.value.discoverEnabled) {
                    _state.update {
                        it.copy(seerrResults = it.seerrResults.takeIf { r -> r.hasItems } ?: SearchResult.Searching)
                    }
                    try {
                        val results =
                            seerrService
                                .search(query)
                                .map { seerrService.createDiscoverItem(it) }
                                .filter { it.type == SeerrItemType.MOVIE || it.type == SeerrItemType.TV }
                        ensureActive()
                        _state.update { it.copy(seerrResults = SearchResult.SuccessSeerr(results)) }
                        suggestionService.addOnline(results)
                        if (typedQuery.isNotBlank()) updateSuggestions(typedQuery)
                        val similar = findSimilar(query, results)
                        ensureActive()
                        _state.update { it.copy(similar = similar) }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.e(ex, "Exception searching Discover")
                        _state.update { it.copy(seerrResults = SearchResult.Error(ex)) }
                    }
                }
            }
        }

        /**
         * Avrana: when the title searched for isn't in the library, what is there that people who like it also like
         */
        private suspend fun findSimilar(
            query: String,
            results: List<DiscoverItem>,
        ): SimilarTitles? {
            val missing = missingTitle(query, results) ?: return null
            return try {
                val items = seerrService.recommendations(missing).filter { it.jellyfinItemId != null }
                if (items.isEmpty()) null else SimilarTitles(missing.title.orEmpty(), SearchResult.SuccessSeerr(items))
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                // Only an extra, so not worth an error on screen
                Timber.w(ex, "Error finding titles similar to %s", missing.id)
                null
            }
        }

        init {
            addCloseable(voiceInputManager)
            viewModelScope.launchIO {
                suggestionService.prepare()
                updateSuggestions(typedQuery)
            }
        }

        override fun navigateTo(destination: Destination) {
            navigationManager.navigateTo(destination)
        }

        override fun canDelete(
            item: BaseItem,
            appPreferences: AppPreferences,
        ): Boolean = mediaManagementService.canDelete(item, appPreferences)

        override fun deleteItem(
            index: Int,
            item: BaseItem,
        ) {
            deleteItem(context, mediaManagementService, item) {
                viewModelScope.launchDefault {
                    refreshItem(item.id)
                }
            }
        }

        private suspend fun refreshItem(itemId: UUID) {
            try {
                val position = position.value
                val searchResult =
                    if (combinedMode) {
                        state.value.combinedResults
                    } else {
                        state.value.includedSearchableTypes.getOrNull(position.row - RESULTS_START)?.let {
                            state.value.results[it]
                        }
                    } ?: return
                val items = (searchResult as? SearchResult.Success)?.items ?: return

                Timber.v("Item refresh: position=%s", position)
                val item = items.getOrNull(position.column)
                // Exact item deleted (eg a movie) or deleted item was within the series
                if (item != null && item.id == itemId) {
                    val newItem =
                        api.libraryApi
                            .getItem(item.id)
                            .content
                            .let { BaseItem(it) }
                    val newList =
                        SearchResult.Success(
                            items.toMutableList().apply {
                                set(position.column, newItem)
                            },
                        )
                    if (combinedMode) {
                        _state.update {
                            it.copy(
                                combinedResults = newList,
                            )
                        }
                    } else {
                        state.value.includedSearchableTypes.getOrNull(position.row - RESULTS_START)?.let { type ->
                            state.value.results[type] = newList
                        }
                    }
                }
            } catch (ex: Exception) {
                Timber.e(ex, "Error refreshing item %s", itemId)
                showToast(context, "Error refreshing")
            }
        }

        override fun setWatched(
            position: Int,
            itemId: UUID,
            played: Boolean,
        ) {
            viewModelScope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
                favoriteWatchManager.setWatched(itemId, played)
                refreshItem(itemId)
            }
        }

        override fun setFavorite(
            position: Int,
            itemId: UUID,
            favorite: Boolean,
        ) {
            viewModelScope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
                favoriteWatchManager.setFavorite(itemId, favorite)
                refreshItem(itemId)
            }
        }

        override fun isAdministrator(): Boolean = serverRepository.currentUserDto?.policy?.isAdministrator == true

        override fun sendReportFor(itemId: UUID) = serverReportService.sendMediaReportFor(itemId)

        fun fetchProgramForDialog(programId: UUID) {
            _programDialogState.update { it.copy(loading = DataLoadingState.Loading) }
            viewModelScope.launchDefault {
                try {
                    val result = liveTvService.fetchProgramForDialog(programId)
                    _programDialogState.update { it.copy(loading = DataLoadingState.Success(result)) }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Error fetching program $programId")
                    _programDialogState.update { it.copy(loading = DataLoadingState.Error(ex)) }
                }
            }
        }

        fun cancelRecording(
            series: Boolean,
            timerId: String?,
        ) {
            viewModelScope.launchIO(ExceptionHandler(autoToast = true)) {
                try {
                    val result = liveTvService.cancelRecording(series, timerId)
                    // TODO update program card?
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Error canceling timer %s, series=%s", timerId, series)
                    showToast(context, "Error: ${ex.localizedMessage}")
                }
            }
        }

        fun record(
            programId: UUID,
            series: Boolean,
        ) {
            viewModelScope.launchIO {
                try {
                    liveTvService.record(programId, series)
                    // TODO update program card?
                    refreshItem(programId)
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Error recording %s, series=%s", programId, series)
                    showToast(context, "Error: ${ex.localizedMessage}")
                }
            }
        }

        fun onClickExcludeSearchableType(type: BaseItemKind) {
            viewModelScope.launchIO {
                try {
                    val state = state.value
                    val updateSearch: Boolean
                    val newExcludes =
                        state.excludedSearchableTypes.toMutableList().apply {
                            if (type in this) {
                                updateSearch = true
                                remove(type)
                            } else {
                                // If combined, need to update, otherwise just hide the newly excluded results
                                updateSearch = combinedMode
                                add(type)
                            }
                        }
                    Timber.v("newExcludes=%s", newExcludes)
                    serverRepository.currentUser?.id?.let { userId ->
                        keyValueService.save(userId, EXCLUDED_SEARCHABLE_TYPES_KEY, newExcludes)
                    }
                    val searchableTypes = determineSearchableTypes(newExcludes)
                    _state.update {
                        it.copy(
                            includedSearchableTypes = searchableTypes,
                            excludedSearchableTypes = newExcludes,
                        )
                    }
                    if (updateSearch && currentQuery.isNotNullOrBlank()) {
                        Timber.d("Need to update search")
                        search(currentQuery, combinedMode, true)
                    }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Exception toggling %s", type)
                    showToast(context, "An error occurred: ${ex.localizedMessage}")
                }
            }
        }

        fun onClickExcludeDiscover() {
            viewModelScope.launchIO {
                try {
                    val newIncludeDiscover = state.value.discoverEnabled.not()
                    Timber.v("newIncludeDiscover=%s", newIncludeDiscover)
                    serverRepository.currentUser?.id?.let { userId ->
                        keyValueService.save(userId, INCLUDE_DISCOVER_KEY, newIncludeDiscover)
                    }
                    _state.update {
                        it.copy(
                            discoverEnabled = newIncludeDiscover,
                        )
                    }
                    if (newIncludeDiscover) {
                        currentQuery?.takeIf { it.isNotNullOrBlank() }?.let { query ->
                            searchSeerr(query)
                        }
                    }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Exception discover")
                    showToast(context, "An error occurred: ${ex.localizedMessage}")
                }
            }
        }

        companion object {
            private const val EXCLUDED_SEARCHABLE_TYPES_KEY = "excludedSearchableTypes"
            private const val INCLUDE_DISCOVER_KEY = "searchIncludeDiscover"
        }
    }

sealed interface SearchResult {
    data object NoQuery : SearchResult

    data object Searching : SearchResult

    data class Error(
        val ex: Exception,
    ) : SearchResult

    data class Success(
        val items: List<BaseItem?>,
    ) : SearchResult

    data class SuccessSeerr(
        val items: List<DiscoverItem>,
    ) : SearchResult
}

/** Whether there is something on screen worth keeping while newer results load */
internal val SearchResult.hasItems: Boolean
    get() =
        when (this) {
            is SearchResult.Success -> items.isNotEmpty()
            is SearchResult.SuccessSeerr -> items.isNotEmpty()
            else -> false
        }

/** Titles in the library that are similar to [title], which isn't */
data class SimilarTitles(
    val title: String,
    val result: SearchResult.SuccessSeerr,
)

/**
 * The title the user is most likely after, if the library doesn't have it.
 *
 * Only once enough was typed that the best match is no longer a coincidence.
 */
internal fun missingTitle(
    query: String,
    results: List<DiscoverItem>,
): DiscoverItem? {
    val q = TitleSuggestions.fold(query)
    if (q.length < 4) return null
    val matching = results.filter { TitleSuggestions.fold(it.title.orEmpty()).startsWith(q) }
    return matching.firstOrNull()?.takeIf { matching.none { match -> match.jellyfinItemId != null } }
}

data class SearchState(
    val results: SnapshotStateMap<BaseItemKind, SearchResult> = SnapshotStateMap(),
    val seerrResults: SearchResult = SearchResult.NoQuery,
    val similar: SimilarTitles? = null,
    val combinedResults: SearchResult = SearchResult.NoQuery,
    val possibleSearchableTypes: List<BaseItemKind> = emptyList(),
    val includedSearchableTypes: List<BaseItemKind> = emptyList(),
    val excludedSearchableTypes: List<BaseItemKind> = emptyList(),
    val discoverEnabled: Boolean = true,
)

private val allSearchableTypes =
    listOf(
        BaseItemKind.MOVIE,
        BaseItemKind.SERIES,
        BaseItemKind.EPISODE,
        BaseItemKind.BOX_SET,
        BaseItemKind.PERSON,
        BaseItemKind.TV_CHANNEL,
        BaseItemKind.LIVE_TV_PROGRAM,
        BaseItemKind.MUSIC_ALBUM,
        BaseItemKind.MUSIC_ARTIST,
        BaseItemKind.AUDIO,
        BaseItemKind.MUSIC_VIDEO,
        BaseItemKind.PLAYLIST,
        BaseItemKind.VIDEO,
        BaseItemKind.PHOTO,
        BaseItemKind.PHOTO_ALBUM,
    )

private const val SEARCH_LIMIT = 50
