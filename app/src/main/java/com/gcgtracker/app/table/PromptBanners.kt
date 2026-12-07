package com.gcgtracker.app.table

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.gcgtracker.core.game.CardView
import com.gcgtracker.core.game.Command
import com.gcgtracker.core.game.TrackStatus

/**
 * "<name> removed?" for every LOST card, with Removed / Still here, plus "It's this card" when
 * exactly one unidentified card seen where it was suggests it (links them) — the same as the phone page.
 */
@Composable
internal fun PromptBanners(cards: List<CardView>, onCommand: (Command) -> Unit, modifier: Modifier = Modifier) {
    val lost = cards.filter { it.card.status == TrackStatus.LOST }
    if (lost.isEmpty()) return
    Column(
        modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (cv in lost) {
            val id = cv.card.trackId
            Row(
                Modifier
                    .background(OverlayPanel, RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${cardName(cv)} removed?", color = Color.White)
                Button(onClick = { onCommand(Command.ConfirmRemoved(id)) }) { Text("Removed") }
                OutlinedButton(onClick = { onCommand(Command.KeepHidden(id)) }, colors = overlayOutlinedColors()) {
                    Text("Still here")
                }
                // Only for a single such card; with several, the player picks one from its sheet.
                val holder = cards.filter {
                    it.card.status == TrackStatus.VISIBLE && it.card.card == null && it.card.suggestedLink == id
                }.singleOrNull()
                if (holder != null) {
                    OutlinedButton(
                        onClick = { onCommand(Command.LinkLost(newTrackId = holder.card.trackId, lostTrackId = id)) },
                        colors = overlayOutlinedColors(),
                    ) { Text("It's this card") }
                }
            }
        }
    }
}

internal fun cardName(cv: CardView) = cv.card.card?.name ?: "Unknown card"
