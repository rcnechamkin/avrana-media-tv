package com.github.damontecres.wholphin.ui.main

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.DatePlayedService
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import com.github.damontecres.wholphin.services.HomeDataService
import com.github.damontecres.wholphin.services.HomePageResolvedSettings
import com.github.damontecres.wholphin.services.HomePageSettingsSource
import com.github.damontecres.wholphin.services.HomeRowConfigDisplay
import com.github.damontecres.wholphin.services.HomeSettingsService
import com.github.damontecres.wholphin.services.LatestNextUpService
import com.github.damontecres.wholphin.services.MediaManagementService
import com.github.damontecres.wholphin.services.NavDrawerService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SavedStateStore
import com.github.damontecres.wholphin.services.ServerReportService
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.services.deleteItem
import com.github.damontecres.wholphin.ui.collectLatestIn
import com.github.damontecres.wholphin.ui.data.RowColumn
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.ui.util.EmptyStringProvider
import com.github.damontecres.wholphin.util.ExceptionHandler
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import com.github.damontecres.wholphin.util.LoadingState
import com.github.damontecres.wholphin.util.ServerConnection
import com.github.damontecres.wholphin.util.StepTimer
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.isServerUnreachable
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.model.api.BaseItemKind
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class HomeViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        val navigationManager: NavigationManager,
        val serverRepository: ServerRepository,
        val serverReportService: ServerReportService,
        private val navDrawerService: NavDrawerService,
        private val homeSettingsService: HomeSettingsService,
        private val homeDataService: HomeDataService,
        private val favoriteWatchManager: FavoriteWatchManager,
        private val datePlayedService: DatePlayedService,
        private val backdropService: BackdropService,
        private val userPreferencesService: UserPreferencesService,
        private val mediaManagementService: MediaManagementService,
        private val latestNextUpService: LatestNextUpService,
        private val savedStateStore: SavedStateStore,
    ) : ViewModel() {
        private val _state = MutableStateFlow(HomeState.EMPTY)
        val state: StateFlow<HomeState> = _state
        val connection: StateFlow<ServerConnection> = serverRepository.connection

        private var dataLoadingJob: Job? = null

        init {
            datePlayedService.invalidateAll()
            combine(
                serverRepository.currentUserDtoFlow,
                homeSettingsService.currentSettings,
                serverRepository.reconnects,
            ) { userDto, settings, _ -> userDto to settings }
                .collectLatestIn(viewModelScope) { (userDto, settings) ->
                    Timber.v(
                        "Got new userDto & settings, userId=%s, settings?=%s",
                        userDto?.id,
                        settings != HomePageResolvedSettings.EMPTY,
                    )
                    dataLoadingJob?.cancel()
                    if (userDto == null) {
                        Timber.d("UserDto is null")
                        _state.update { HomeState.EMPTY }
                        return@collectLatestIn
                    }
                    if (state.value.userId != userDto.id) {
                        Timber.d("User changed")
                        _state.update { HomeState.EMPTY.copy(userId = userDto.id) }
                    }
                    if (state.value.homeRows.isEmpty()) showSavedHome(userDto.id)
                    if (connection.value == ServerConnection.OFFLINE) showOffline()
                    if (settings == HomePageResolvedSettings.EMPTY || userDto.id != settings.userId) {
                        Timber.d("No home settings for the user yet")
                        return@collectLatestIn
                    }
                    dataLoadingJob =
                        viewModelScope.launchIO {
                            loadHomeRows(userDto, settings)
                        }
                }
            serverRepository.connection.collectLatestIn(viewModelScope) { connection ->
                if (connection == ServerConnection.OFFLINE) showOffline()
            }
        }

        /** With nothing to show, say so instead of loading forever */
        private fun showOffline() {
            _state.update {
                if (it.homeRows.isEmpty()) {
                    it.copy(loadingState = LoadingState.Error(context.getString(R.string.avrana_offline)))
                } else {
                    it
                }
            }
        }

        /**
         * Avrana: show the home page as it was last time until the server answers
         */
        private suspend fun showSavedHome(userId: UUID) {
            val saved = savedStateStore.getHome(userId) ?: return
            val rows = saved.rows.map { it.toState() }
            if (!hasFirstRow(rows)) return
            Timber.d("Showing saved home page, %s rows", rows.size)
            val settings =
                HomePageResolvedSettings(
                    userId,
                    HomePageSettingsSource.UNSET,
                    saved.rows.mapIndexed { index, row -> HomeRowConfigDisplay(index, row.title, row.config) },
                )
            _state.update { HomeState(LoadingState.Success, LoadingState.Loading, rows, settings, userId) }
        }

        fun retry() {
            serverRepository.requestCheck()
            init()
        }

        fun init() {
            viewModelScope.launchIO {
                Timber.d("init HomeViewModel")
                serverRepository.currentUserDto?.let { userDto ->
                    if (dataLoadingJob?.isActive == false) {
                        // Without settings, the rows are loaded when those arrive
                        val settings = homeSettingsService.currentSettings.value
                        if (userDto.id == settings.userId) {
                            dataLoadingJob =
                                viewModelScope.launchIO {
                                    loadHomeRows(userDto, settings)
                                }
                        } else {
                            Timber.d(
                                "Init user IDs don't match: %s vs %s",
                                userDto.id,
                                settings.userId,
                            )
                        }
                    } else {
                        Timber.v("Data loading job is active")
                    }
                }
            }
        }

        suspend fun loadHomeRows(
            userDto: ServerUserConfig,
            settings: HomePageResolvedSettings,
        ) {
            Timber.i("Starting loadHomeRows")
            val timer = StepTimer()
            try {
                val preferences = userPreferencesService.getCurrent()
                val prefs = preferences.appPreferences.homePagePreferences

                val libraries =
                    navDrawerService.getAllUserLibraries(userDto.id, userDto.tvAccess)
                timer.step("libraries")

                val state = state.value

                // Refreshing if a load has already occurred and the rows haven't significantly changed
                val refresh =
                    state.loadingState == LoadingState.Success && state.settings == settings
                Timber.v(
                    "refresh=%s, state.loadingState=%s, %s rows",
                    refresh,
                    state.loadingState,
                    settings.rows.size,
                )
                _state.update {
                    val rows = if (refresh) it.homeRows else reuseRows(it, settings)
                    // Never go back to a loading page from one that is already in use
                    val inUse =
                        it.loadingState == LoadingState.Success &&
                            rows.any { row -> row is HomeRowLoadingState.Success && row.items.isNotEmpty() }
                    it.copy(
                        loadingState = if (refresh || inUse || hasFirstRow(rows)) LoadingState.Success else LoadingState.Loading,
                        refreshState = LoadingState.Loading,
                        settings = settings,
                        homeRows = rows,
                        userId = userDto.id,
                    )
                }

                val semaphore = Semaphore(4)
                var unreachable: Throwable? = null

                coroutineScope {
                    val deferred =
                        settings.rows
                            .map { row ->
                                val fetch: suspend () -> HomeRowLoadingState = {
                                    Timber.v("Fetching row: %s", row)
                                    try {
                                        homeDataService.fetchDataForRow(
                                            row = row.config,
                                            scope = viewModelScope,
                                            prefs = prefs,
                                            userDto = userDto,
                                            libraries = libraries,
                                            limit = prefs.maxItemsPerRow,
                                            isRefresh = refresh,
                                        )
                                    } catch (ex: CancellationException) {
                                        throw ex
                                    } catch (ex: InvalidStatusException) {
                                        if (ex.status == 404) {
                                            Timber.w(ex, "404 on row %s", row)
                                            HomeRowLoadingState.Success(
                                                row.title,
                                                emptyList(),
                                            )
                                        } else {
                                            Timber.e(
                                                ex,
                                                "Error %s on row %s",
                                                ex.status,
                                                row,
                                            )
                                            HomeRowLoadingState.Error(
                                                row.title,
                                                exception = ex,
                                            )
                                        }
                                    } catch (ex: Exception) {
                                        Timber.e(ex, "Error on row %s", row)
                                        HomeRowLoadingState.Error(
                                            row.title,
                                            exception = ex,
                                        )
                                    }
                                }
                                async(WholphinDispatchers.IO) {
                                    if (row.config is HomeRowConfig.AvranaRequestedAvailable) {
                                        // Waits for the Seerr sign-in, which must not hold up the others
                                        fetch()
                                    } else {
                                        semaphore.withPermit { fetch() }
                                    }
                                }
                            }

                    // Replace rows as they complete
                    val remaining = deferred.withIndex().toMutableList()
                    var firstRow = true
                    while (remaining.isNotEmpty()) {
                        val (rowIndex, rowData) =
                            select {
                                // "Return" the first remaining that is completed
                                remaining
                                    .forEach { (rowIndex, deferred) ->
                                        deferred.onAwait { rowIndex to it }
                                    }
                            }
                        Timber.v("Got row data index=%s", rowIndex)
                        remaining.removeIf { it.index == rowIndex }
                        if (firstRow) timer.step("first row")
                        firstRow = false
                        val failure = (rowData as? HomeRowLoadingState.Error)?.exception?.takeIf { it.isServerUnreachable }
                        if (failure != null) {
                            unreachable = failure
                            // What was there before is still useful when the connection is lost
                            if (_state.value.homeRows.getOrNull(rowIndex) is HomeRowLoadingState.Success) continue
                        }
                        _state.update { state ->
                            val newRows =
                                state.homeRows.toMutableList().apply {
                                    set(rowIndex, rowData)
                                }
                            state.copy(
                                homeRows = newRows,
                                // Show the page without waiting for the slowest row
                                loadingState =
                                    if (hasFirstRow(newRows)) LoadingState.Success else state.loadingState,
                            )
                        }
                    }
                    _state.update {
                        it.copy(
                            loadingState = LoadingState.Success,
                            refreshState = unreachable?.let(LoadingState::Error) ?: LoadingState.Success,
                        )
                    }
                }
                timer.step("other rows")
                Timber.i("Home timing: %s rows, %s", settings.rows.size, timer)
                unreachable?.let(serverRepository::reportFailure)
                if (unreachable == null) {
                    savedStateStore.saveHome(userDto.id, settings.rows.map { it.config }.zip(_state.value.homeRows))
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.e(ex, "Exception during home page loading")
                serverRepository.reportFailure(ex)
                if (state.value.loadingState == LoadingState.Success) {
                    // The page itself tells that the server can't be reached
                    if (!ex.isServerUnreachable) showToast(context, "Error refreshing home: ${ex.localizedMessage}")
                    _state.update { it.copy(refreshState = LoadingState.Error(ex)) }
                } else {
                    _state.update {
                        it.copy(loadingState = LoadingState.Error(ex))
                    }
                }
            }
        }

        fun setWatched(
            itemId: UUID,
            played: Boolean,
        ) = viewModelScope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
            favoriteWatchManager.setWatched(itemId, played)
            withContext(WholphinDispatchers.Main) {
                init()
            }
        }

        fun setFavorite(
            itemId: UUID,
            favorite: Boolean,
        ) = viewModelScope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
            favoriteWatchManager.setFavorite(itemId, favorite)
            withContext(WholphinDispatchers.Main) {
                init()
            }
        }

        fun updateBackdrop(item: BaseItem) {
            viewModelScope.launchIO {
                backdropService.submit(item)
            }
        }

        fun deleteItem(
            position: RowColumn,
            item: BaseItem,
        ) {
            deleteItem(context, mediaManagementService, item) {
                viewModelScope.launchDefault {
                    val row = state.value.homeRows.getOrNull(position.row)
                    if (row is HomeRowLoadingState.Success) {
                        _state.update {
                            val newRow =
                                row.items.toMutableList().apply {
                                    removeAt(position.column)
                                }
                            it.copy(
                                homeRows =
                                    it.homeRows.toMutableList().apply {
                                        set(position.row, row.copy(items = newRow))
                                    },
                            )
                        }
                    }
                }
            }
        }

        fun canDelete(
            item: BaseItem,
            appPreferences: AppPreferences,
        ): Boolean = mediaManagementService.canDelete(item, appPreferences)

        fun removeFromNextUp(item: BaseItem) {
            if (item.type == BaseItemKind.EPISODE) {
                viewModelScope.launchDefault {
                    serverRepository.currentUser?.id?.let { userId ->
                        latestNextUpService.removeFromNextUp(userId, item)
                        init()
                    }
                }
            } else {
                Timber.w("Item is not an episode %s", item.id)
            }
        }
    }

data class HomeState(
    val loadingState: LoadingState,
    val refreshState: LoadingState,
    val homeRows: List<HomeRowLoadingState>,
    val settings: HomePageResolvedSettings,
    val userId: UUID? = null,
) {
    companion object {
        val EMPTY =
            HomeState(
                LoadingState.Pending,
                LoadingState.Pending,
                emptyList(),
                HomePageResolvedSettings.EMPTY,
            )
    }
}

/** Whether the page is shown with something in it, be it from last time or from the server */
internal val HomeState.isDrawn: Boolean
    get() =
        loadingState == LoadingState.Success &&
            homeRows.any { it is HomeRowLoadingState.Success && it.items.isNotEmpty() }

/**
 * Whether a row is a "is watching" type
 */
private fun isWatchingRow(row: HomeRowConfig) =
    row is HomeRowConfig.ContinueWatching ||
        row is HomeRowConfig.NextUp ||
        row is HomeRowConfig.ContinueWatchingCombined

/**
 * The rows for these settings, with what is already shown for them. Rows are matched by their configuration, because
 * the settings may have changed since the shown ones were loaded.
 */
internal fun reuseRows(
    state: HomeState,
    settings: HomePageResolvedSettings,
): List<HomeRowLoadingState> {
    val shown =
        state.settings.rows
            .zip(state.homeRows)
            .filter { (_, row) -> row is HomeRowLoadingState.Success }
            .groupByTo(mutableMapOf(), { it.first.config }, { it.second })
    return settings.rows.map { shown[it.config]?.removeFirstOrNull() ?: HomeRowLoadingState.Pending(it.title) }
}

/**
 * Whether the topmost row that will be shown is known. Showing the page any earlier would put the focus on a lower row,
 * and then push that down as the rows above it arrive.
 */
internal fun hasFirstRow(rows: List<HomeRowLoadingState>): Boolean {
    val firstShown = rows.firstOrNull { it !is HomeRowLoadingState.Success || it.items.isNotEmpty() }
    return firstShown is HomeRowLoadingState.Success
}
