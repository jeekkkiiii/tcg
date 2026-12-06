package com.gcgtracker.core.game

import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.cards.CardKind
import com.gcgtracker.core.cards.CardKinds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val MINUS = "−"
private const val UNKNOWN = "Unknown card"

private class UndoEntry(
    val label: String,
    val before: Map<Int, TableCard?>,
    val turn: Side,
    val turnNumber: Int,
)

private class Fail(msg: String) : Exception(msg)

private fun fail(msg: String): Nothing = throw Fail(msg)

class GameSession(
    private val cardDb: CardDb,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val cards = HashMap<Int, TableCard>()
    private val sideNames = mutableMapOf(Side.A to "Player A", Side.B to "Player B")
    private var turn = Side.A
    private var turnNumber = 1
    private var version = 0L
    private var logSeq = 0L
    private var customSeq = 0
    private val log = ArrayDeque<LogEntry>()
    private val undo = ArrayDeque<UndoEntry>()

    private val _view = MutableStateFlow(build())
    val view: StateFlow<GameView> = _view.asStateFlow()

    fun putCard(card: TableCard) = synchronized(lock) {
        cards[card.trackId] = card
        bump()
    }

    fun apply(cmd: Command, who: String): Result<Unit> = synchronized(lock) {
        try {
            run(cmd, who)
            Result.success(Unit)
        } catch (e: Fail) {
            Result.failure(IllegalArgumentException(e.message))
        }
    }

    // ---- internals (all under lock) ----

    private fun bump() {
        version++
        _view.value = build()
    }

    private fun build() = GameView(
        version = version,
        sideNames = sideNames.toMap(),
        turn = turn,
        turnNumber = turnNumber,
        cards = cards.values.filter { !it.ignored }.sortedBy { it.trackId }.map { it.toView() },
        log = log.toList().asReversed(),
        canUndo = undo.isNotEmpty(),
    )

    private fun name(c: TableCard) = c.card?.name ?: UNKNOWN

    private fun addLog(who: String, text: String) {
        log.addLast(LogEntry(++logSeq, clock(), who, text))
        while (log.size > 50) log.removeFirst()
    }

    private fun get(id: Int) = cards[id] ?: fail("unknown track $id")

    private fun identified(id: Int): TableCard {
        val c = get(id)
        if (c.card == null) fail("track $id is not identified")
        return c
    }

    /** Records an undoable edit: [ids] are the cards whose before-image is saved. */
    private fun commit(who: String, text: String, ids: Collection<Int>, edit: () -> Unit) {
        val before = ids.associateWith { cards[it] }
        val entry = UndoEntry(text, before, turn, turnNumber)
        edit()
        undo.addLast(entry)
        while (undo.size > 100) undo.removeFirst()
        addLog(who, "$who: $text")
        bump()
    }

    private fun fmt(n: Int) = if (n < 0) "$MINUS${-n}" else "+$n"

    private fun applyIdentity(c: TableCard, def: CardDef) =
        if (def.kind.isBase) c.copy(card = def, suggestedLink = null, pilot = null, restedOverride = null)
        else c.copy(card = def, suggestedLink = null)

    private fun run(cmd: Command, who: String) {
        when (cmd) {
            is Command.Identify -> {
                val def = cardDb.byId(cmd.cardId)?.takeIf { it.kind in CardKinds.TABLE }
                    ?: fail("unknown or non-table card ${cmd.cardId}")
                val c = get(cmd.trackId)
                val text = identifyText(c, def)
                commit(who, text, listOf(c.trackId)) { cards[c.trackId] = applyIdentity(c, def) }
            }
            is Command.IdentifyCustom -> {
                val c = get(cmd.trackId)
                if (cmd.name.isBlank()) fail("blank name")
                if (cmd.ap < 0 || cmd.hp < 1) fail("invalid stats")
                val def = CardDef(
                    id = "custom-${c.trackId}-${++customSeq}",
                    name = cmd.name.trim(),
                    kind = if (cmd.isBase) CardKind.BASE else CardKind.UNIT,
                    ap = cmd.ap, hp = cmd.hp, set = "CUSTOM",
                )
                val text = if (c.card == null) {
                    "added custom card ${def.name} (AP ${def.ap} / HP ${def.hp})"
                } else {
                    "changed ${name(c)} to ${def.name} (AP ${def.ap} / HP ${def.hp})"
                }
                commit(who, text, listOf(c.trackId)) { cards[c.trackId] = applyIdentity(c, def) }
            }
            is Command.Damage -> {
                val c = identified(cmd.trackId)
                val newDamage = maxOf(0, c.damage + cmd.delta)
                val actual = newDamage - c.damage
                if (actual == 0) fail("no change")
                val text = if (actual > 0) "${name(c)} $MINUS$actual HP" else "${name(c)} +${-actual} HP"
                commit(who, text, listOf(c.trackId)) { cards[c.trackId] = c.copy(damage = newDamage) }
            }
            is Command.SetPilot -> {
                val c = identified(cmd.trackId)
                if (c.card!!.kind.isBase) fail("bases cannot have pilots")
                val pilot = cmd.cardId?.let { id ->
                    cardDb.byId(id)?.takeIf { it.kind in CardKinds.PILOTS } ?: fail("unknown pilot $id")
                }
                val text = if (pilot != null) "paired ${pilot.name} with ${name(c)}"
                else "removed pilot from ${name(c)}"
                commit(who, text, listOf(c.trackId)) { cards[c.trackId] = c.copy(pilot = pilot) }
            }
            is Command.AddBuff -> {
                val c = identified(cmd.trackId)
                if (cmd.ap == 0 && cmd.hp == 0) fail("empty buff")
                val parts = buildList {
                    if (cmd.ap != 0) add("${fmt(cmd.ap)} AP")
                    if (cmd.hp != 0) add("${fmt(cmd.hp)} HP")
                }.joinToString(" ")
                val text = "${name(c)} $parts " + if (cmd.permanent) "permanently" else "this turn"
                commit(who, text, listOf(c.trackId)) {
                    cards[c.trackId] = if (cmd.permanent) {
                        c.copy(permBuff = Buff(c.permBuff.ap + cmd.ap, c.permBuff.hp + cmd.hp))
                    } else {
                        c.copy(turnBuff = Buff(c.turnBuff.ap + cmd.ap, c.turnBuff.hp + cmd.hp))
                    }
                }
            }
            is Command.SetRested -> {
                val c = identified(cmd.trackId)
                val text = when (cmd.rested) {
                    true -> "rested ${name(c)}"
                    false -> "set ${name(c)} active"
                    null -> "${name(c)} rested: auto"
                }
                commit(who, text, listOf(c.trackId)) { cards[c.trackId] = c.copy(restedOverride = cmd.rested) }
            }
            is Command.Ignore -> {
                val c = get(cmd.trackId)
                commit(who, "ignored ${name(c)}", listOf(c.trackId)) { cards[c.trackId] = c.copy(ignored = true) }
            }
            is Command.ConfirmRemoved -> {
                val c = get(cmd.trackId)
                commit(who, "removed ${name(c)}", listOf(c.trackId)) { cards.remove(c.trackId) }
            }
            is Command.KeepHidden -> {
                val c = get(cmd.trackId)
                if (c.status != TrackStatus.LOST) fail("track ${c.trackId} is not lost")
                commit(who, "kept ${name(c)}", listOf(c.trackId)) {
                    cards[c.trackId] = c.copy(status = TrackStatus.HIDDEN)
                }
            }
            is Command.LinkLost -> {
                val lost = get(cmd.lostTrackId)
                val new = get(cmd.newTrackId)
                if (lost.trackId == new.trackId) fail("cannot link a card to itself")
                if (lost.status !in setOf(TrackStatus.LOST, TrackStatus.HIDDEN, TrackStatus.RESTORING)) {
                    fail("track ${lost.trackId} is not lost")
                }
                commit(who, "re-linked ${name(lost)}", listOf(new.trackId, lost.trackId)) {
                    cards[new.trackId] = new.withStatsFrom(lost).copy(suggestedLink = null)
                    cards.remove(lost.trackId)
                }
            }
            Command.EndTurn -> {
                val touched = cards.values.filter { it.turnBuff != Buff() }.map { it.trackId }
                commit(who, "ended turn", touched) {
                    for (id in touched) cards[id] = cards.getValue(id).copy(turnBuff = Buff())
                    if (turn == Side.B) turnNumber++
                    turn = if (turn == Side.A) Side.B else Side.A
                }
            }
            Command.Undo -> {
                val e = undo.lastOrNull() ?: fail("nothing to undo")
                undo.removeLast()
                for ((id, b) in e.before) {
                    val cur = cards[id]
                    if (b == null) cards.remove(id)
                    else cards[id] = if (cur != null) {
                        b.copy(x = cur.x, y = cur.y, status = cur.status, detectedRested = cur.detectedRested)
                    } else b.copy(status = TrackStatus.HIDDEN)
                }
                turn = e.turn
                turnNumber = e.turnNumber
                addLog(who, "$who: undid “${e.label}”")
                bump()
            }
            Command.NewGame -> {
                for ((id, c) in cards.entries.toList()) {
                    if (c.status != TrackStatus.VISIBLE) cards.remove(id)
                    else cards[id] = TableCard(c.trackId, c.side, c.x, c.y, c.status, c.detectedRested)
                }
                undo.clear()
                log.clear()
                turn = Side.A
                turnNumber = 1
                bump()
            }
            is Command.RenameSide -> {
                val n = cmd.name.trim()
                if (n.isEmpty()) fail("blank name")
                val old = sideNames.getValue(cmd.side)
                sideNames[cmd.side] = n
                addLog(who, "$who: renamed $old to $n")
                bump()
            }
        }
    }

    private fun identifyText(c: TableCard, def: CardDef) =
        if (c.card == null) "identified ${def.name}" else "changed ${name(c)} to ${def.name}"
}
