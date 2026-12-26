package com.github.damontecres.wholphin.ui.search

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.AssistChip
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.util.KnownTitle

/** What to offer below the search box: guesses for what is being typed, or earlier searches while it is empty */
data class SearchSuggestions(
    val titles: List<KnownTitle> = emptyList(),
    val recent: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = titles.isEmpty() && recent.isEmpty()
}

/**
 * Avrana: one line of suggestions directly below the search box, where the on-screen keyboard doesn't cover them.
 *
 * The icon tells apart titles that can be played now, titles that can only be requested, and earlier searches.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SearchSuggestionsRow(
    suggestions: SearchSuggestions,
    onClick: (String) -> Unit,
    onClearRecent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (suggestions.isEmpty) return
    val listState = rememberLazyListState()
    val first = remember { FocusRequester() }
    // The best guess is always the first one
    LaunchedEffect(suggestions) { listState.scrollToItem(0) }
    LazyRow(
        state = listState,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .focusRestorer(first)
                .focusGroup(),
    ) {
        items(suggestions.titles.size) { index ->
            val title = suggestions.titles[index]
            SuggestionChip(
                text = title.name,
                icon = if (title.inLibrary) Icons.Default.PlayArrow else Icons.Default.Add,
                iconDescription =
                    stringResource(
                        if (title.inLibrary) R.string.avrana_search_in_library else R.string.avrana_search_not_in_library,
                    ),
                onClick = { onClick(title.name) },
                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
            )
        }
        if (suggestions.titles.isEmpty()) {
            items(suggestions.recent.size) { index ->
                val text = suggestions.recent[index]
                SuggestionChip(
                    text = text,
                    icon = Icons.Default.Refresh,
                    iconDescription = stringResource(R.string.avrana_search_recent),
                    onClick = { onClick(text) },
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                )
            }
            item {
                AssistChip(onClick = onClearRecent) {
                    Text(stringResource(R.string.avrana_search_clear_recent))
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SuggestionChip(
    text: String,
    icon: ImageVector,
    iconDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AssistChip(
        onClick = onClick,
        modifier = modifier.widthIn(max = 320.dp),
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = iconDescription,
                modifier = Modifier.size(18.dp),
            )
        },
    ) {
        Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
