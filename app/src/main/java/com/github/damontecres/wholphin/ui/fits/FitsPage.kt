package com.github.damontecres.wholphin.ui.fits

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.FITS_IN_MINUTES
import com.github.damontecres.wholphin.ui.cards.GridCard
import com.github.damontecres.wholphin.ui.components.ErrorMessage
import com.github.damontecres.wholphin.ui.components.LoadingPage
import com.github.damontecres.wholphin.ui.components.TabDetails
import com.github.damontecres.wholphin.ui.components.TabbedPage
import com.github.damontecres.wholphin.ui.detail.CardGrid
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.tryRequestFocus
import com.github.damontecres.wholphin.ui.util.ResArgStringProvider
import com.github.damontecres.wholphin.util.DataLoadingState

/**
 * Avrana: what can be watched in the time there is
 */
@Composable
fun FitsPage(
    preferences: UserPreferences,
    series: Boolean,
    modifier: Modifier = Modifier,
    viewModel: FitsViewModel =
        hiltViewModel<FitsViewModel, FitsViewModel.Factory>(
            key = "fits-$series",
            creationCallback = { it.create(series) },
        ),
) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.onShown() }
    FitsContent(
        state = state,
        showClock = preferences.appPreferences.interfacePreferences.showClock,
        onSelectMinutes = viewModel::selectMinutes,
        onRetryFits = viewModel::loadFits,
        navigateTo = viewModel::navigateTo,
        modifier = modifier,
    )
}

@Composable
fun FitsContent(
    state: FitsState,
    showClock: Boolean,
    onSelectMinutes: (Int) -> Unit,
    onRetryFits: () -> Unit,
    navigateTo: (Destination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs =
        remember {
            FITS_IN_MINUTES.map {
                TabDetails(ResArgStringProvider(R.string.avrana_fits_in, arrayOf(it.toString())))
            }
        }
    // Opening the page or coming back to it focuses its content, but someone trying the choices stays there
    var focusContent by rememberSaveable { mutableStateOf(true) }
    val leaveTo = { destination: Destination ->
        focusContent = true
        navigateTo(destination)
    }
    // The button disappears, so what replaces it takes the focus
    val retry = {
        focusContent = true
        onRetryFits()
    }

    TabbedPage(
        selectedTabIndex = FITS_IN_MINUTES.indexOf(state.minutes),
        tabs = tabs,
        updateSelectedTabIndex = { index ->
            focusContent = false
            onSelectMinutes(FITS_IN_MINUTES[index])
        },
        isShowClock = showClock,
        modifier = modifier,
    ) { _, tab ->
        LoadedContent(state.fits, focusContent, retry) { items ->
            if (items.isNotEmpty()) {
                key(state.minutes) {
                    FittingItems(items, focusContent, leaveTo)
                }
            } else {
                Message(stringResource(R.string.avrana_fits_none, state.minutes.toString()), tab.tabFocusRequester)
            }
        }
    }
}

@Composable
private fun <T> LoadedContent(
    state: DataLoadingState<T>,
    focusWhileLoading: Boolean,
    onRetry: () -> Unit,
    content: @Composable (T) -> Unit,
) {
    when (state) {
        DataLoadingState.Pending,
        DataLoadingState.Loading,
        -> LoadingPage(focusEnabled = focusWhileLoading)

        is DataLoadingState.Error -> ErrorMessage(state.message, state.exception, onRetry = onRetry)

        is DataLoadingState.Success -> content(state.data)
    }
}

@Composable
private fun Message(
    text: String,
    focusRequester: FocusRequester,
) {
    // There is nothing to focus here
    LaunchedEffect(Unit) { focusRequester.tryRequestFocus() }
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(16.dp),
    )
}

@Composable
private fun FittingItems(
    items: List<BaseItem>,
    requestFocus: Boolean,
    navigateTo: (Destination) -> Unit,
) {
    var position by rememberSaveable { mutableIntStateOf(0) }
    var hasFocus by remember { mutableStateOf(false) }
    // Before the focused card is removed, which takes the focus away
    val hadFocus = remember(items.size) { hasFocus }
    // The grid can't focus another card once its focused one is gone, so that takes a new grid
    var generation by remember { mutableIntStateOf(0) }
    var focusGrid by remember { mutableStateOf(requestFocus) }
    LaunchedEffect(items.size) {
        if (position > items.lastIndex) {
            position = items.lastIndex
            focusGrid = hadFocus
            generation++
        }
    }
    key(generation) {
        FittingItemsGrid(
            items = items,
            initialPosition = position,
            requestFocus = focusGrid,
            onPosition = { position = it },
            navigateTo = navigateTo,
            modifier = Modifier.onFocusChanged { hasFocus = it.hasFocus },
        )
    }
}

@Composable
private fun FittingItemsGrid(
    items: List<BaseItem>,
    initialPosition: Int,
    requestFocus: Boolean,
    onPosition: (Int) -> Unit,
    navigateTo: (Destination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (requestFocus) gridFocusRequester.tryRequestFocus() }
    CardGrid(
        pager = items,
        onClickItem = { index, item -> navigateTo(item.destination(index)) },
        onLongClickItem = { _, _ -> },
        onClickPlay = { _, item -> navigateTo(Destination.Playback(item)) },
        letterPosition = { -1 },
        gridFocusRequester = gridFocusRequester,
        showJumpButtons = false,
        showLetterButtons = false,
        initialPosition = initialPosition,
        positionCallback = { _, position -> onPosition(position) },
        modifier = modifier.fillMaxSize(),
        cardContent = { (item, _, onClick, onLongClick, widthPx, mod) ->
            GridCard(
                item = item,
                onClick = onClick,
                onLongClick = onLongClick,
                fillWidth = widthPx,
                modifier = mod,
            )
        },
    )
}
