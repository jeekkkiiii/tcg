package com.gcgtracker.app.table

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.cards.CardKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Search the card list: (query, kinds) → matches. Called off the main thread. */
typealias CardSearchFn = (String, Set<CardKind>) -> List<CardDef>

private const val DEBOUNCE_MS = 200L

/**
 * A search field with its results. Searching starts [DEBOUNCE_MS] after the last keystroke and
 * runs on [Dispatchers.Default]; typing again cancels it, so stale results are never shown.
 * Picking a result clears the field.
 */
@Composable
internal fun CardSearch(
    placeholder: String,
    kinds: Set<CardKind>,
    search: CardSearchFn,
    onPick: (CardDef) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CardDef>?>(null) }
    val currentSearch by rememberUpdatedState(search)
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(query, kinds) {
        // Results for the previous text must not stay tappable while the new search waits.
        results = null
        val q = query.trim()
        if (q.isEmpty()) return@LaunchedEffect
        delay(DEBOUNCE_MS)
        // withContext re-checks for cancellation on return, so an outdated search is dropped.
        results = withContext(Dispatchers.Default) { currentSearch(q, kinds) }
    }

    Column(modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(placeholder) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth(),
        )
        val list = results ?: return@Column
        if (list.isEmpty()) {
            Text("No matches", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        }
        for (d in list) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        onPick(d)
                        query = ""
                        results = null
                        keyboard?.hide()
                    }
                    .padding(horizontal = 8.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.bodyLarge)
                    Text(d.id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(statsLine(d), style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
        }
    }
}

/** `AP 3 · HP 4`; bases have no AP, so `Base · HP 3`. */
internal fun statsLine(d: CardDef) = if (d.kind.isBase) "Base · HP ${d.hp}" else "AP ${d.ap} · HP ${d.hp}"
