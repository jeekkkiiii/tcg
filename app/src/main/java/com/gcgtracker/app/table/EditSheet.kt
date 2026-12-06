package com.gcgtracker.app.table

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gcgtracker.app.AppGraph
import com.gcgtracker.core.cards.CardKinds
import com.gcgtracker.core.game.CardView
import com.gcgtracker.core.game.Command

private const val MAX_CUSTOM_NAME = 40
private val searchBundled: CardSearchFn = { q, kinds -> AppGraph.cardDb.search(q, kinds) }

/**
 * Edits one card, mirroring the phone page's panel. Unidentified: the link suggestion first,
 * card search, Custom card and Ignore. Identified: name and stats, Damage −/+, Pilot, buffs with a
 * This turn / Permanent toggle, Rested Auto/Active/Rested, Change card and Remove (ignores it). Bases have no
 * AP, pilot, AP buff or rested controls. [linkName] names the lost card the suggestion points at.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditSheet(
    card: CardView,
    onCommand: (Command) -> Unit,
    onDismiss: () -> Unit,
    linkName: String? = null,
    search: CardSearchFn = searchBundled,
) {
    // Opens straight to full height (no half-expanded stop), like the phone's panel.
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        // Fresh local state (search text, toggles) for each card.
        key(card.card.trackId) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (card.card.card == null) {
                    UnidentifiedEdit(card, linkName, onCommand, onDismiss, search)
                } else {
                    IdentifiedEdit(card, onCommand, onDismiss, search)
                }
            }
        }
    }
}

@Composable
private fun UnidentifiedEdit(
    cv: CardView,
    linkName: String?,
    onCommand: (Command) -> Unit,
    onDismiss: () -> Unit,
    search: CardSearchFn,
) {
    val id = cv.card.trackId
    Text("Unknown card", style = MaterialTheme.typography.titleLarge)
    cv.card.suggestedLink?.let { lost ->
        Button(onClick = { onCommand(Command.LinkLost(newTrackId = id, lostTrackId = lost)) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (linkName != null) "Same as lost $linkName?" else "Same as a lost card?")
        }
    }
    Section("Identify card")
    CardSearch("Search card name…", CardKinds.TABLE, search, onPick = { onCommand(Command.Identify(id, it.id)) })
    var custom by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { custom = !custom }) { Text("Custom card") }
        OutlinedButton(
            onClick = {
                onCommand(Command.Ignore(id))
                onDismiss()
            },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text("Ignore") }
    }
    if (custom) CustomCardForm(id, onCommand, onDone = { custom = false })
}

@Composable
private fun IdentifiedEdit(
    cv: CardView,
    onCommand: (Command) -> Unit,
    onDismiss: () -> Unit,
    search: CardSearchFn,
) {
    val c = cv.card
    val def = c.card ?: return
    val id = c.trackId
    val isBase = def.kind.isBase

    // Header: name and current stats.
    Column {
        Text(def.name, style = MaterialTheme.typography.titleLarge)
        val label = ChipText.of(cv)
        Text(label.text, style = MaterialTheme.typography.titleMedium)
        label.warning?.let { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) }
    }

    Stepper("Damage", value = c.damage.toString(), canDecrease = c.damage > 0) { onCommand(Command.Damage(id, it)) }

    Section("Buff")
    var permanent by remember { mutableStateOf(false) }
    Segmented(listOf("This turn" to false, "Permanent" to true), selected = permanent, onSelect = { permanent = it })
    if (!isBase) {
        Stepper("AP buff (${signed(c.turnBuff.ap)} turn, ${signed(c.permBuff.ap)} perm)") {
            onCommand(Command.AddBuff(id, ap = it, hp = 0, permanent = permanent))
        }
    }
    Stepper("HP buff (${signed(c.turnBuff.hp)} turn, ${signed(c.permBuff.hp)} perm)") {
        onCommand(Command.AddBuff(id, ap = 0, hp = it, permanent = permanent))
    }
    Text(
        if (permanent) "Buffs last all game." else "Buffs clear at end of turn.",
        style = MaterialTheme.typography.bodySmall,
    )

    if (!isBase) {
        Section("Rested")
        Segmented(
            listOf("Auto" to null, "Active" to false, "Rested" to true),
            selected = c.restedOverride,
            onSelect = { onCommand(Command.SetRested(id, it)) },
        )

        Section("Pilot")
        val pilot = c.pilot
        if (pilot != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(pilot.name, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = { onCommand(Command.SetPilot(id, null)) }) { Text("Remove") }
            }
        } else {
            Text("No pilot paired")
        }
        CardSearch("Search pilot…", CardKinds.PILOTS, search, onPick = { onCommand(Command.SetPilot(id, it.id)) })
    }

    Section("Change card")
    CardSearch("Search card name…", CardKinds.TABLE, search, onPick = { onCommand(Command.Identify(id, it.id)) })
    var custom by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { custom = !custom }) { Text("Custom card") }
        Button(
            onClick = {
                // Ignore, not ConfirmRemoved (same as the phone's button): the card's track is still
                // live, so deleting it would leave a tracked card with no session card, and Undo would
                // bring it back HIDDEN where the tablet can't show or tap it. Ignore keeps the track
                // and hides it, and Undo makes it visible again. The LOST prompt's Removed still sends
                // ConfirmRemoved, because there the track is already gone.
                onCommand(Command.Ignore(id))
                onDismiss()
            },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        ) { Text("Remove") }
    }
    if (custom) CustomCardForm(id, onCommand, onDone = { custom = false })
}

@Composable
private fun Section(title: String) {
    Column {
        HorizontalDivider()
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
    }
}

/** − [value] label + ; reports −1 / +1. */
@Composable
private fun Stepper(label: String, value: String? = null, canDecrease: Boolean = true, onDelta: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { onDelta(-1) }, enabled = canDecrease) { Text("−") }
        if (value != null) Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, modifier = Modifier.weight(1f, fill = false))
        OutlinedButton(onClick = { onDelta(1) }) { Text("+") }
    }
}

@Composable
private fun <T> Segmented(options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in options) {
            if (value == selected) Button(onClick = { onSelect(value) }) { Text(label) }
            else OutlinedButton(onClick = { onSelect(value) }) { Text(label) }
        }
    }
}

/** Name, AP, HP and unit/base for a card that isn't in the list. */
@Composable
private fun CustomCardForm(trackId: Int, onCommand: (Command) -> Unit, onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var ap by remember { mutableStateOf("0") }
    var hp by remember { mutableStateOf("1") }
    var isBase by remember { mutableStateOf(false) }
    val apN = ap.toIntOrNull()
    val hpN = hp.toIntOrNull()
    val valid = name.isNotBlank() && apN != null && apN >= 0 && hpN != null && hpN >= 1
    val number = KeyboardOptions(keyboardType = KeyboardType.Number)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(MAX_CUSTOM_NAME) },
            label = { Text("Card name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!isBase) {
                OutlinedTextField(ap, { ap = it.filter(Char::isDigit).take(2) }, label = { Text("AP") },
                    singleLine = true, keyboardOptions = number, modifier = Modifier.width(96.dp))
            }
            OutlinedTextField(hp, { hp = it.filter(Char::isDigit).take(2) }, label = { Text("HP") },
                singleLine = true, keyboardOptions = number, modifier = Modifier.width(96.dp))
            Checkbox(checked = isBase, onCheckedChange = { isBase = it })
            Text("Base")
        }
        Button(
            enabled = valid,
            onClick = {
                onCommand(Command.IdentifyCustom(trackId, name.trim(), if (isBase) 0 else apN!!, hpN!!, isBase))
                onDone()
            },
        ) { Text("Add custom card") }
    }
}

private fun signed(n: Int) = if (n > 0) "+$n" else n.toString()
