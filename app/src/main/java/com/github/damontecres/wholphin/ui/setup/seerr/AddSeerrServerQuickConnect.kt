package com.github.damontecres.wholphin.ui.setup.seerr

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.ui.components.EditTextBox
import com.github.damontecres.wholphin.ui.components.TextButton
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import com.github.damontecres.wholphin.ui.tryRequestFocus
import com.github.damontecres.wholphin.util.LoadingState

/**
 * Avrana: add a Seerr server using Jellyfin Quick Connect. Only the URL is needed: the app approves the
 * Quick Connect code itself as the Jellyfin user it is signed in as, so no password is typed.
 */
@Composable
fun AddSeerrServerQuickConnect(
    initialUrl: String,
    onSubmit: (url: String) -> Unit,
    status: LoadingState,
    modifier: Modifier = Modifier,
) {
    var error by remember(status) { mutableStateOf((status as? LoadingState.Error)?.localizedMessage) }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            modifier
                .focusGroup()
                .padding(16.dp)
                .wrapContentSize(),
    ) {
        var url by remember { mutableStateOf(initialUrl) }
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.tryRequestFocus() }
        Text(
            text = stringResource(R.string.seerr_quick_connect),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(
            text = stringResource(R.string.seerr_quick_connect_summary),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(
                text = stringResource(R.string.url),
                modifier =
                    Modifier
                        .width(90.dp)
                        .padding(end = 8.dp),
            )
            EditTextBox(
                value = url,
                onValueChange = {
                    error = null
                    url = it
                },
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                    ),
                keyboardActions = KeyboardActions(onGo = { if (url.isNotNullOrBlank()) onSubmit.invoke(url) }),
                isInputValid = { true },
                modifier = Modifier.focusRequester(focusRequester),
            )
        }
        error?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.titleLarge,
            )
        }
        TextButton(
            stringRes = R.string.submit,
            onClick = { onSubmit.invoke(url) },
            enabled = error.isNullOrBlank() && url.isNotNullOrBlank() && status !is LoadingState.Loading,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}
