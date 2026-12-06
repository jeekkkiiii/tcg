package com.gcgtracker.app.table

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gcgtracker.core.game.GameView

internal val OverlayPanel = Color(0xCC000000)
private val ButtonPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)

@Composable
internal fun overlayOutlinedColors() = ButtonDefaults.outlinedButtonColors(
    containerColor = Color(0x99000000),
    contentColor = Color.White,
    disabledContainerColor = Color(0x66000000),
    disabledContentColor = Color(0x80FFFFFF),
)

/** The turn indicator and the table's actions, over the top of the video. */
@Composable
internal fun TopBar(
    view: GameView,
    onEndTurn: () -> Unit,
    onUndo: () -> Unit,
    onLog: () -> Unit,
    onJoin: () -> Unit,
    onSetup: () -> Unit,
    onNewGame: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(OverlayPanel, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Turn ${view.turnNumber} · ${view.sideNames[view.turn].orEmpty()}",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onEndTurn, contentPadding = ButtonPadding) { Text("End Turn") }
        OutlinedButton(onClick = onUndo, enabled = view.canUndo, colors = overlayOutlinedColors(), contentPadding = ButtonPadding) {
            Text("Undo")
        }
        OutlinedButton(onClick = onLog, colors = overlayOutlinedColors(), contentPadding = ButtonPadding) { Text("Log") }
        OutlinedButton(onClick = onJoin, colors = overlayOutlinedColors(), contentPadding = ButtonPadding) { Text("Join") }
        OutlinedButton(onClick = onSetup, colors = overlayOutlinedColors(), contentPadding = ButtonPadding) { Text("Setup") }
        OutlinedButton(onClick = onNewGame, colors = overlayOutlinedColors(), contentPadding = ButtonPadding) { Text("New Game") }
    }
}

/** Asks before [onConfirm] wipes the game. */
@Composable
internal fun NewGameDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start a new game?") },
        text = {
            Text(
                "All stats, the log and the undo history are cleared. Cards on the table stay and " +
                    "need to be identified again.",
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text("New Game") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
