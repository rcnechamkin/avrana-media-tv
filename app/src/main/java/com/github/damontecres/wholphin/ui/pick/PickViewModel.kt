package com.github.damontecres.wholphin.ui.pick

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.FitsInLibrary
import com.github.damontecres.wholphin.services.FitsInService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SurpriseService
import com.github.damontecres.wholphin.ui.collectLatestIn
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.util.DataLoadingState
import com.github.damontecres.wholphin.util.successValue
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

/**
 * Avrana: for people who don't know what to watch
 */
@HiltViewModel
class PickViewModel
    @Inject
    constructor(
        private val serverRepository: ServerRepository,
        private val surpriseService: SurpriseService,
        private val fitsInService: FitsInService,
        private val navigationManager: NavigationManager,
        private val backdropService: BackdropService,
    ) : ViewModel() {
        private val _state = MutableStateFlow(PickState())
        val state: StateFlow<PickState> = _state

        @Volatile
        private var pickJob: Job? = null

        @Volatile
        private var fitsJob: Job? = null

        /** Everything picked since the page was opened */
        @Volatile
        private var picked = emptySet<UUID>()

        /** Loaded once for all of the choices of time */
        @Volatile
        private var library: FitsInLibrary? = null

        private var leftPage = false

        init {
            serverRepository.current
                .map { it?.user?.id }
                .distinctUntilChanged()
                .collectLatestIn(viewModelScope) { userId ->
                    pickJob?.cancelAndJoin()
                    fitsJob?.cancelAndJoin()
                    picked = emptySet()
                    library = null
                    _state.value = PickState()
                    if (userId != null) loadPick(userId)
                }
        }

        fun anotherOne() {
            val userId = serverRepository.currentUser?.id ?: return
            if (pickJob?.isActive != true) loadPick(userId)
        }

        private fun loadPick(userId: UUID) {
            _state.update { if (it.pick is DataLoadingState.Success) it else it.copy(pick = DataLoadingState.Loading) }
            pickJob =
                viewModelScope.launchDefault {
                    try {
                        val current = state.value.pick.successValue
                        var next = surpriseService.pick(userId, picked)
                        if (next == null && picked.isNotEmpty()) {
                            // Start over, but not with the one on the screen
                            picked = setOfNotNull(current?.id)
                            next = surpriseService.pick(userId, picked)
                        }
                        next?.let { picked = picked + it.id }
                        _state.update {
                            it.copy(
                                pick = DataLoadingState.Success(next ?: current),
                                because = if (next != null) surpriseService.because(userId, next.id) else it.because,
                                onlyOne = next == null && current != null,
                            )
                        }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.e(ex, "Error picking something")
                        serverRepository.reportFailure(ex)
                        _state.update { it.copy(pick = DataLoadingState.Error(ex)) }
                    }
                }
        }

        /**
         * Show what fits in the minutes, or the random pick if null
         */
        fun selectMinutes(minutes: Int?) {
            _state.update { it.copy(minutes = minutes) }
            if (minutes == null) return
            if (library != null) {
                showFits()
            } else if (fitsJob?.isActive != true) {
                loadFits()
            }
        }

        fun loadFits() {
            val userId = serverRepository.currentUser?.id ?: return
            if (library == null) _state.update { it.copy(fits = DataLoadingState.Loading) }
            fitsJob =
                viewModelScope.launchDefault {
                    try {
                        library = fitsInService.load(userId)
                        showFits()
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.e(ex, "Error loading what fits")
                        serverRepository.reportFailure(ex)
                        // What was loaded before is better than nothing
                        if (library == null) _state.update { it.copy(fits = DataLoadingState.Error(ex)) }
                    }
                }
        }

        private fun showFits() {
            val library = library ?: return
            _state.update {
                if (it.minutes == null) it else it.copy(fits = DataLoadingState.Success(library.fitsIn(it.minutes)))
            }
        }

        fun navigateTo(destination: Destination) {
            leftPage = true
            navigationManager.navigateTo(destination)
        }

        /**
         * Whoever comes back to the page may have watched something meanwhile
         */
        fun onShown() {
            if (!leftPage) return
            leftPage = false
            if (library != null && fitsJob?.isActive != true) loadFits()
            val item = state.value.pick.successValue ?: return
            val userId = serverRepository.currentUser?.id ?: return
            if (pickJob?.isActive == true) return
            pickJob =
                viewModelScope.launchDefault {
                    try {
                        val refreshed = surpriseService.refresh(userId, item)
                        _state.update { it.copy(pick = DataLoadingState.Success(refreshed)) }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.w(ex, "Error refreshing the pick")
                    }
                }
        }

        fun updateBackdrop(item: BaseItem?) {
            viewModelScope.launchIO {
                if (item != null) backdropService.submit(item) else backdropService.clearBackdrop()
            }
        }
    }

/**
 * @param pick the random pick, or null if everything has been watched
 * @param because something they watched that the pick is much like, if there is
 * @param onlyOne whether there is nothing else to pick
 * @param minutes the chosen time, or null while showing the random pick
 * @param fits what fits in the chosen time
 */
data class PickState(
    val pick: DataLoadingState<BaseItem?> = DataLoadingState.Pending,
    val because: String? = null,
    val onlyOne: Boolean = false,
    val minutes: Int? = null,
    val fits: DataLoadingState<List<BaseItem>> = DataLoadingState.Pending,
)
