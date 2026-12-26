package com.github.damontecres.wholphin.ui.components

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.services.NextSeasonOfferService
import com.github.damontecres.wholphin.ui.nav.Destination

/**
 * Avrana: offers to request the season after the one that was just finished
 *
 * @param canShow whether nothing would be interrupted; the offer waits until then
 */
@Composable
fun NextSeasonOfferDialog(
    service: NextSeasonOfferService,
    canShow: Boolean,
    navigateTo: (Destination) -> Unit,
) {
    val current by service.offer.collectAsState()
    val offer = current
    if (offer != null && canShow) {
        BasicDialog(
            onDismissRequest = { service.decline(offer) },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            ConfirmDialogContent(
                title = offer.series.title.orEmpty(),
                body = stringResource(R.string.avrana_next_season_offer, offer.season),
                onCancel = { service.decline(offer) },
                onConfirm = {
                    service.clear(offer)
                    navigateTo(Destination.DiscoveredItem(offer.series))
                },
                modifier = Modifier.width(480.dp),
                cancelStringRes = R.string.avrana_next_season_not_now,
                confirmStringRes = R.string.avrana_next_season_request,
            )
        }
    }
}
