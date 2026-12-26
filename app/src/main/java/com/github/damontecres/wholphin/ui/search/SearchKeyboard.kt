package com.github.damontecres.wholphin.ui.search

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R

private const val KEYS_PER_ROW = 6
private val KEY_ROWS = (('a'..'z') + ('1'..'9') + '0').chunked(KEYS_PER_ROW)
private val KEY_GAP = 4.dp

/** How wide the keyboard is, for laying out what goes next to it */
internal val SEARCH_KEYBOARD_WIDTH = 236.dp

/**
 * Avrana: letters that stay on the screen next to the suggestions and results, so either is one press away. The TV's own
 * keyboard, which covers them, still opens from the search box for anything that isn't here.
 *
 * Letters typed on a real keyboard work too while the focus is here.
 *
 * @param onEdit gets how a key changes what has been typed. It has to be applied to the latest text, because keys can be
 * pressed faster than the screen is updated.
 */
@Composable
fun SearchKeyboard(
    onEdit: ((String) -> String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstKey = remember { FocusRequester() }
    Column(
        verticalArrangement = Arrangement.spacedBy(KEY_GAP),
        modifier =
            modifier
                .width(SEARCH_KEYBOARD_WIDTH)
                .onPreviewKeyEvent { event ->
                    val edit = editFor(event) ?: return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown) onEdit(edit)
                    true
                }.focusRestorer(firstKey)
                .focusGroup(),
    ) {
        KeyRow {
            WideKey(
                label = stringResource(R.string.avrana_key_space),
                onClick = { onEdit(String::addSpace) },
            )
            WideKey(
                label = stringResource(R.string.avrana_key_delete),
                onClick = { onEdit(String::dropLastCharacter) },
            )
            WideKey(
                label = stringResource(R.string.avrana_key_clear),
                onClick = { onEdit { "" } },
            )
        }
        KEY_ROWS.forEachIndexed { rowIndex, keys ->
            KeyRow {
                keys.forEachIndexed { index, char ->
                    SearchKey(
                        label = char.toString(),
                        onClick = { onEdit { it + char } },
                        modifier = if (rowIndex == 0 && index == 0) Modifier.focusRequester(firstKey) else Modifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun KeyRow(content: @Composable RowScope.() -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(KEY_GAP),
        modifier = Modifier.fillMaxWidth().height(36.dp),
        content = content,
    )
}

@Composable
private fun RowScope.WideKey(
    label: String,
    onClick: () -> Unit,
) = SearchKey(label, onClick, small = true)

@Composable
private fun RowScope.SearchKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(6.dp)),
        // The keys are too close together to grow
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .6f),
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                focusedContainerColor = MaterialTheme.colorScheme.inverseSurface,
                focusedContentColor = MaterialTheme.colorScheme.inverseOnSurface,
                pressedContainerColor = MaterialTheme.colorScheme.inverseSurface.copy(alpha = .8f),
                pressedContentColor = MaterialTheme.colorScheme.inverseOnSurface,
            ),
        modifier =
            modifier
                .weight(1f)
                .fillMaxHeight()
                .semantics { contentDescription = label },
    ) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
        }
    }
}

/** What this key of a real keyboard does to the text, or null if it isn't for typing */
private fun editFor(event: KeyEvent): ((String) -> String)? {
    // Enter and the center button press the focused key
    val char = event.utf16CodePoint.takeIf { it > ' '.code && it < 0xFFFF }?.toChar()
    return when {
        event.key == Key.Backspace -> String::dropLastCharacter
        event.key == Key.Spacebar -> String::addSpace
        char != null && !char.isISOControl() && !char.isSurrogate() -> { text -> text + char }
        else -> null
    }
}

/** Nothing starts with a space, and two in a row are never useful */
private fun String.addSpace(): String = if (isEmpty() || endsWith(' ')) this else "$this "

/** Unlike [dropLast], this doesn't leave half of a character that takes up two */
internal fun String.dropLastCharacter(): String =
    if (isEmpty()) this else substring(0, offsetByCodePoints(length, -1))
