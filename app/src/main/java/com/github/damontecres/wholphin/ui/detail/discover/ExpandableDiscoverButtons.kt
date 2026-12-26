package com.github.damontecres.wholphin.ui.detail.discover

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.Trailer
import com.github.damontecres.wholphin.ui.components.ExpandableFaButton
import com.github.damontecres.wholphin.ui.components.ExpandablePlayButton
import com.github.damontecres.wholphin.ui.components.TrailerButton
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlin.time.Duration

@Composable
fun ExpandableDiscoverButtons(
    canRequest: Boolean,
    canCancel: Boolean,
    canManageBlocklist: Boolean,
    availability: SeerrAvailability,
    trailers: List<Trailer>?,
    requestOnClick: () -> Unit,
    cancelOnClick: () -> Unit,
    goToOnClick: () -> Unit,
    moreOnClick: () -> Unit,
    toggleBlocklistOnClick: () -> Unit,
    trailerOnClick: (Trailer) -> Unit,
    buttonOnFocusChanged: (FocusState) -> Unit,
    modifier: Modifier = Modifier,
    pendingOnClick: () -> Unit = {},
    canRequestMore: Boolean = false,
    canCancelMore: Boolean = false,
) {
    val firstFocus = remember { FocusRequester() }
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(8.dp),
        modifier =
            modifier
                .focusGroup()
                .focusRestorer(firstFocus),
    ) {
        val text =
            when (availability) {
                // Deleted from the library, so it can be requested again
                SeerrAvailability.UNKNOWN,
                SeerrAvailability.DELETED,
                -> R.string.request

                SeerrAvailability.PENDING -> R.string.pending

                SeerrAvailability.PROCESSING -> R.string.processing

                SeerrAvailability.PARTIALLY_AVAILABLE,
                SeerrAvailability.AVAILABLE,
                -> R.string.go_to

                SeerrAvailability.BLOCKLISTED -> R.string.blocklisted
            }
        val icon =
            when (availability) {
                SeerrAvailability.UNKNOWN,
                SeerrAvailability.DELETED,
                -> R.string.fa_download

                SeerrAvailability.PENDING,
                SeerrAvailability.PROCESSING,
                -> R.string.fa_clock

                SeerrAvailability.PARTIALLY_AVAILABLE,
                SeerrAvailability.AVAILABLE,
                -> R.string.fa_play

                SeerrAvailability.BLOCKLISTED -> R.string.fa_xmark
            }
        item("first") {
            ExpandableFaButton(
                title = text,
                iconStringRes = icon,
                enabled =
                    when (availability) {
                        SeerrAvailability.UNKNOWN,
                        SeerrAvailability.DELETED,
                        -> canRequest

                        SeerrAvailability.PENDING,
                        SeerrAvailability.PROCESSING,
                        SeerrAvailability.PARTIALLY_AVAILABLE,
                        SeerrAvailability.AVAILABLE,
                        -> true

                        SeerrAvailability.BLOCKLISTED -> canManageBlocklist
                    },
                onClick = {
                    when (availability) {
                        SeerrAvailability.UNKNOWN,
                        SeerrAvailability.DELETED,
                        -> {
                            requestOnClick.invoke()
                        }

                        SeerrAvailability.PENDING,
                        SeerrAvailability.PROCESSING,
                        -> {
                            pendingOnClick.invoke()
                        }

                        SeerrAvailability.PARTIALLY_AVAILABLE,
                        SeerrAvailability.AVAILABLE,
                        -> {
                            goToOnClick.invoke()
                        }

                        SeerrAvailability.BLOCKLISTED -> {
                            if (canManageBlocklist) toggleBlocklistOnClick.invoke()
                        }
                    }
                },
                modifier =
                    Modifier
                        .focusRequester(firstFocus)
                        .onFocusChanged(buttonOnFocusChanged),
            )
        }
        // Avrana: a series stays available when a new season is announced
        if (availability == SeerrAvailability.PARTIALLY_AVAILABLE ||
            (availability == SeerrAvailability.AVAILABLE && canRequestMore)
        ) {
            item("request_partial") {
                ExpandableFaButton(
                    title = R.string.request,
                    iconStringRes = R.string.fa_download,
                    onClick = {
                        // The button goes away once every new season is requested
                        firstFocus.tryRequestFocus()
                        requestOnClick.invoke()
                    },
                    modifier =
                        Modifier
                            .onFocusChanged(buttonOnFocusChanged),
                )
            }
        }

        // Avrana: while a series is available, only the member's own request for more of it can be cancelled
        val showCancel = if (availability == SeerrAvailability.AVAILABLE) canCancelMore else canCancel
        if (showCancel) {
            item("cancel") {
                ExpandablePlayButton(
                    title = R.string.cancel,
                    icon = Icons.Default.Delete,
                    onClick = {
                        firstFocus.tryRequestFocus()
                        cancelOnClick.invoke()
                    },
                    resume = Duration.ZERO,
                    enabled = showCancel,
                    modifier =
                        Modifier
                            .onFocusChanged(buttonOnFocusChanged),
                )
            }
        }

        if (canManageBlocklist && availability != SeerrAvailability.BLOCKLISTED) {
            item("blocklist") {
                ExpandableFaButton(
                    title = R.string.blocklist_verb,
                    iconStringRes = R.string.fa_xmark,
                    onClick = {
                        firstFocus.tryRequestFocus()
                        toggleBlocklistOnClick.invoke()
                    },
                    enabled = canManageBlocklist && availability != SeerrAvailability.BLOCKLISTED,
                    modifier =
                        Modifier
                            .onFocusChanged(buttonOnFocusChanged),
                )
            }
        }

        if (trailers != null) {
            item("trailers") {
                TrailerButton(
                    trailers = trailers,
                    trailerOnClick = trailerOnClick,
                    modifier = Modifier.onFocusChanged(buttonOnFocusChanged),
                )
            }
        }

        // More button
        // No functionality yet
//        item("more") {
//            ExpandablePlayButton(
//                R.string.more,
//                Duration.ZERO,
//                Icons.Default.MoreVert,
//                { moreOnClick.invoke() },
//                Modifier
//                    .onFocusChanged(buttonOnFocusChanged),
//            )
//        }
    }
}
