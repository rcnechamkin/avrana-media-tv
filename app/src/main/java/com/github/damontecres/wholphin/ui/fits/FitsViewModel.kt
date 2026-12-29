package com.github.damontecres.wholphin.ui.fits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.FitsInLibrary
import com.github.damontecres.wholphin.services.FitsInService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.collectLatestIn
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.util.DataLoadingState
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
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

/**
 * Avrana: for people who only have so much time
 */
@HiltViewModel(assistedFactory = FitsViewModel.Factory::class)
class FitsViewModel
    @AssistedInject
    constructor(
        private val serverRepository: ServerRepository,
        private val fitsInService: FitsInService,
        private val navigationManager: NavigationManager,
        private val backdropService: BackdropService,
        /** Whether to show episodes instead of films */
        @param:Assisted private val series: Boolean,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(series: Boolean): FitsViewModel
        }

        /** Few films are shorter, and most episodes are */
        private val initialMinutes = if (series) 60 else 90

        private val _state = MutableStateFlow(FitsState(initialMinutes))
        val state: StateFlow<FitsState> = _state

        @Volatile
        private var fitsJob: Job? = null

        /** Loaded once for all of the choices of time */
        @Volatile
        private var library: FitsInLibrary? = null

        private var leftPage = false

        init {
            serverRepository.current
                .map { it?.user?.id }
                .distinctUntilChanged()
                .collectLatestIn(viewModelScope) { userId ->
                    fitsJob?.cancelAndJoin()
                    library = null
                    _state.value = FitsState(initialMinutes)
                    if (userId != null) loadFits()
                }
        }

        fun selectMinutes(minutes: Int) {
            _state.update { it.copy(minutes = minutes) }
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
                        library = fitsInService.load(userId, series)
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
                it.copy(fits = DataLoadingState.Success(library.fitsIn(it.minutes)))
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
            viewModelScope.launchIO { backdropService.clearBackdrop() }
            if (!leftPage) return
            leftPage = false
            if (library != null && fitsJob?.isActive != true) loadFits()
        }
    }

/**
 * @param minutes the chosen time
 * @param fits what fits in the chosen time
 */
data class FitsState(
    val minutes: Int,
    val fits: DataLoadingState<List<BaseItem>> = DataLoadingState.Pending,
)
