package com.github.damontecres.wholphin.ui.detail.series

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.services.RecapEntry
import com.github.damontecres.wholphin.ui.components.ScrollableDialog
import com.github.damontecres.wholphin.ui.formatSeasonEpisode

/**
 * Avrana: what happened in the episodes that were watched before this one
 */
@Composable
fun StorySoFarDialog(
    recap: List<RecapEntry>,
    onDismissRequest: () -> Unit,
) {
    ScrollableDialog(
        onDismissRequest = onDismissRequest,
        width = 680.dp,
        maxHeight = 440.dp,
        itemSpacing = 16.dp,
    ) {
        item {
            Text(
                text = stringResource(R.string.avrana_story_so_far),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        items(recap, key = { it.id.toString() }) { episode ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text =
                        listOfNotNull(
                            formatSeasonEpisode(episode.season, episode.number),
                            episode.title,
                        ).joinToString(" - "),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = episode.overview.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
