package com.gcgtracker.app.table

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.gcgtracker.core.game.LogEntry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Newest-first log entries shown in the drawer. */
private const val LOG_LIMIT = 50

private val TIME = DateTimeFormatter.ofPattern("HH:mm")

/**
 * A side drawer with the game log, newest first (GameView.log already is). Each entry's text
 * already starts with who made the edit. Tapping outside closes it.
 */
@Composable
internal fun LogDrawer(
    log: List<LogEntry>,
    showDetections: Boolean,
    onShowDetections: (Boolean) -> Unit,
    onSnapshot: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
    ) {
        Surface(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(400.dp)
                // Swallow taps on the panel so they don't close it.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Log", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("Close") }
                }
                Text("Debug", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onSnapshot) { Text("Snapshot") }
                    Text("Show detections", modifier = Modifier.weight(1f).padding(start = 16.dp))
                    Switch(checked = showDetections, onCheckedChange = onShowDetections)
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                val entries = log.take(LOG_LIMIT)
                if (entries.isEmpty()) {
                    Text("No edits yet", modifier = Modifier.padding(top = 12.dp))
                } else {
                    val zone = remember { ZoneId.systemDefault() }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(entries, key = { it.seq }) { e ->
                            Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    TIME.format(Instant.ofEpochMilli(e.atMs).atZone(zone)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(e.text, style = MaterialTheme.typography.bodyMedium)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
