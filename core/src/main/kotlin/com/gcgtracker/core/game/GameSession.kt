package com.gcgtracker.core.game

import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.cards.CardKind
import com.gcgtracker.core.cards.CardKinds
import com.gcgtracker.core.persist.SavedGame
import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.core.track.TableView
import com.gcgtracker.core.track.TrackEvent
import com.gcgtracker.core.track.Tracker
import com.gcgtracker.core.track.TrackerConfig
import com.gcgtracker.core.track.tableDist
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val MINUS = "−"
private const val UNKNOWN = "Unknown card"

/** Long side (table-height units) assumed for a card the tracker never measured. */
private const val DEFAULT_LONG_SIDE = 0.08f

/** How long a RESTORING card waits to be re-linked before it becomes LOST. */
private const val RESTORE_WINDOW_MS = 10_000L

private val REVIVABLE = setOf(TrackStatus.HIDDEN, TrackStatus.LOST)

/** Longest side name and custom card name; longer ones are cut. */
const val MAX_SIDE_NAME = 24
const val MAX_CUSTOM_NAME = 40

/** Largest change one Damage or AddBuff command can make to each value. */
private const val MAX_STEP = 99

/** Range of damage and of each buff total. */
private const val MIN_TOTAL = -99
private const val MAX_TOTAL = 999

private fun step(n: Int) = n.coerceIn(-MAX_STEP, MAX_STEP)

private fun total(n: Int) = n.coerceIn(MIN_TOTAL, MAX_TOTAL)

/** Trims [raw] and cuts it to [max] characters; fails if nothing is left. */
private fun cleanName(raw: String, max: Int): String {
    val n = raw.trim().take(max).trim()
    if (n.isEmpty()) fail("blank name")
    return n
}

private class UndoEntry(
    val label: String,
    var before: Map<Int, TableCard?>,
    val turn: Side,
    val turnNumber: Int,
    /** Undoing puts re-inserted cards back with their saved status (LinkLost) instead of HIDDEN. */
    val keepStatus: Boolean = false,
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
    private val trackerCfg = TrackerConfig()
    private var tracker: Tracker? = null
    private var setup: TableSetup? = null

    /** Last measured long side per track id, for relink reach once a card is no longer tracked. */
    private val longSides = HashMap<Int, Float>()

    /** Deadline (clock ms) after which a RESTORING card becomes LOST. */
    private val restoreDeadlines = HashMap<Int, Long>()

    private val _view = MutableStateFlow(build())
    val view: StateFlow<GameView> = _view.asStateFlow()

    fun putCard(card: TableCard) = synchronized(lock) {
        cards[card.trackId] = card
        bump()
    }

    /**
     * Starts tracking with a new table setup. Earlier tracks mean nothing in the new geometry:
     * unidentified and ignored cards are dropped; identified cards become RESTORING (10 s relink
     * window from now) so their stats survive and re-attach by position. Not logged, not undoable.
     * A setup equal to the current one changes nothing (cards keep their tracks).
     */
    fun setSetup(setup: TableSetup) = synchronized(lock) {
        if (setup == this.setup) return@synchronized
        val maxUsed = (cards.keys.asSequence() + undo.asSequence().flatMap { it.before.keys }).maxOrNull() ?: 0
        val firstId = maxOf(maxUsed + 1, tracker?.nextId ?: 1)
        tracker = Tracker(setup, trackerCfg, firstId)
        this.setup = setup
        val deadline = clock() + RESTORE_WINDOW_MS
        for ((id, c) in cards.entries.toList()) {
            when {
                c.card == null || c.ignored -> cards.remove(id)
                else -> {
                    cards[id] = c.copy(status = TrackStatus.RESTORING, suggestedLink = null)
                    restoreDeadlines[id] = deadline
                }
            }
        }
        longSides.keys.retainAll(cards.keys)
        restoreDeadlines.keys.retainAll(cards.keys)
        bump()
    }

    /** Feeds one frame's detections to the tracker. Not logged, not undoable; bumps only on change. */
    fun onDetections(dets: List<Detection>, nowMs: Long) = synchronized(lock) {
        val t = tracker ?: return@synchronized
        var changed = false
        // A new track may continue only an id that still has a card on the table.
        val events = t.update(dets, nowMs) { id -> cards[id]?.ignored == false }
        // Tracks appearing this frame that have not been applied yet (for mutual-nearest checks).
        val pending = events.filterIsInstance<TrackEvent.Appeared>().toMutableList()
        for (e in events) {
            if (e is TrackEvent.Appeared) pending.remove(e)
            changed = onTrackEvent(e, pending) || changed
        }
        changed = reviveLiveTracks(t) || changed
        changed = expireRestoring(nowMs) || changed
        if (changed) bump()
    }

    /** Snapshot of the game for persistence: identified, non-ignored cards only. */
    fun save(): SavedGame = synchronized(lock) {
        SavedGame(
            sideNames = sideNames.toMap(),
            turn = turn,
            turnNumber = turnNumber,
            cards = cards.values.filter { it.card != null && !it.ignored }.sortedBy { it.trackId },
            log = log.toList(),
        )
    }

    /**
     * Replaces the session state with [s]. Every card becomes RESTORING and re-attaches to a
     * detection near its saved position; after 10 s from [nowMs] it becomes LOST. Undo is cleared.
     */
    fun restore(s: SavedGame, nowMs: Long) = synchronized(lock) {
        cards.clear()
        restoreDeadlines.clear()
        longSides.clear()
        undo.clear()
        log.clear()
        sideNames[Side.A] = s.sideNames[Side.A] ?: "Player A"
        sideNames[Side.B] = s.sideNames[Side.B] ?: "Player B"
        turn = s.turn
        turnNumber = s.turnNumber
        s.log.forEach { log.addLast(it) }
        logSeq = log.maxOfOrNull { it.seq } ?: 0L
        for (c in s.cards) {
            if (c.card == null || c.ignored) continue
            cards[c.trackId] = c.copy(status = TrackStatus.RESTORING, suggestedLink = null)
            restoreDeadlines[c.trackId] = nowMs + RESTORE_WINDOW_MS
        }
        setup?.let { st ->
            val firstId = maxOf((cards.keys.maxOrNull() ?: 0) + 1, tracker?.nextId ?: 1)
            tracker = Tracker(st, trackerCfg, firstId)
        }
        bump()
    }

    /**
     * A HIDDEN or LOST card whose track the tracker still follows is on the table: make it VISIBLE
     * at the track's place (its prompt goes away), and drop suggestions pointing at it. This
     * happens e.g. when Undo brings back a card removed while it was still in view: the session
     * restores it HIDDEN, but no Appeared event will ever come for a track that never left.
     * RESTORING cards are left alone (they re-attach by position). Returns whether any changed.
     */
    private fun reviveLiveTracks(t: Tracker): Boolean {
        val live = t.live()
        val revived = cards.values.filter {
            it.status in REVIVABLE && it.trackId in live
        }
        for (c in revived) {
            val track = live.getValue(c.trackId)
            cards[c.trackId] = c.copy(
                status = TrackStatus.VISIBLE,
                x = track.center.x,
                y = track.center.y,
                detectedRested = track.rested,
            )
            for (id in suggesting(c.trackId)) cards[id] = cards.getValue(id).copy(suggestedLink = null)
        }
        return revived.isNotEmpty()
    }

    /** RESTORING cards past their window become LOST (with the usual suggestion); returns whether any did. */
    private fun expireRestoring(nowMs: Long): Boolean {
        restoreDeadlines.keys.retainAll { cards[it]?.status == TrackStatus.RESTORING }
        val due = restoreDeadlines.filterValues { nowMs > it }.keys.sorted()
        for (id in due) {
            restoreDeadlines.remove(id)
            val lost = cards.getValue(id).copy(status = TrackStatus.LOST)
            cards[id] = lost
            suggestionHolderFor(lost)?.let { cards[it.trackId] = it.copy(suggestedLink = id) }
        }
        return due.isNotEmpty()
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
        dropDanglingLinks()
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
        tableView = setup?.view ?: TableView.PLAYER_SIDE,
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
    private fun commit(
        who: String, text: String, ids: Collection<Int>, keepStatus: Boolean = false, edit: () -> Unit,
    ) {
        val before = ids.associateWith { cards[it] }
        val entry = UndoEntry(text, before, turn, turnNumber, keepStatus)
        edit()
        undo.addLast(entry)
        while (undo.size > 100) undo.removeFirst()
        addLog(who, "$who: $text")
        bump()
    }

    /**
     * The card [old] now lives on as track [new] (a RESTORING card re-attached by the tracker,
     * which is not itself undoable): earlier undo entries must act on [new], or undoing them would
     * bring back a second copy under [old]. An entry that already holds [new] keeps its own
     * before-image for it. (LinkLost needs no rename: it is undoable, so every earlier entry is
     * reached only after the link itself is undone, which brings [old] back.)
     */
    private fun renameInUndo(old: Int, new: Int) {
        for (u in undo) {
            if (old !in u.before) continue
            val m = LinkedHashMap(u.before)
            val img = m.remove(old)
            if (new !in m) m[new] = img?.copy(trackId = new)
            u.before = m
        }
    }

    /** Invariant: a suggestedLink always names a card that still exists. */
    private fun dropDanglingLinks() {
        for (e in cards.entries) {
            val link = e.value.suggestedLink ?: continue
            if (link !in cards) e.setValue(e.value.copy(suggestedLink = null))
        }
    }

    /** Ids of cards whose suggestedLink points at [id] (so undo can restore their suggestion). */
    private fun suggesting(id: Int) = cards.values.filter { it.suggestedLink == id }.map { it.trackId }

    private fun dist(a: TableCard, b: Pt) = tableDist(Pt(a.x, a.y), b, aspect())

    /**
     * For a card that just went LOST or HIDDEN: the nearest VISIBLE, unidentified, non-ignored card
     * without a suggestion within relink reach of it. Covers a card lifted and put back slightly
     * off, whose new track appeared while the old one was still in its grace period.
     */
    private fun suggestionHolderFor(gone: TableCard): TableCard? {
        val reach = trackerCfg.relinkFactor * (longSides[gone.trackId] ?: DEFAULT_LONG_SIDE)
        val at = Pt(gone.x, gone.y)
        return cards.values
            .filter {
                it.trackId != gone.trackId && it.status == TrackStatus.VISIBLE && it.card == null &&
                    !it.ignored && it.suggestedLink == null
            }
            .map { it to dist(it, at) }
            .filter { it.second < reach }
            .minByOrNull { it.second }?.first
    }

    /**
     * The RESTORING card a newly appeared track [e] may take over silently, or null. Only when
     * unambiguous: the nearest RESTORING card R is within reach, the runner-up RESTORING card is at
     * least twice as far (or absent), and [e] is R's nearest candidate among the unidentified
     * VISIBLE cards and the tracks still [pending] this frame (mutual nearest). Otherwise the
     * caller offers R as a suggestion only.
     */
    private fun restoringFor(e: TrackEvent.Appeared, pending: List<TrackEvent.Appeared>): Pair<TableCard, Boolean>? {
        val ranked = cards.values
            .filter { it.status == TrackStatus.RESTORING && !it.ignored }
            .map { it to dist(it, e.center) }
            .sortedBy { it.second }
        val (r, d1) = ranked.firstOrNull() ?: return null
        if (d1 >= trackerCfg.relinkFactor * e.longSide) return null
        val runnerUpFar = ranked.size < 2 || ranked[1].second >= 2 * d1
        val at = Pt(r.x, r.y)
        val others = cards.values
            .filter { it.status == TrackStatus.VISIBLE && it.card == null && !it.ignored && it.trackId != e.id }
            .map { dist(it, at) } + pending.filter { it.id != e.id }.map { tableDist(it.center, at, aspect()) }
        val mutual = others.none { it < d1 }
        return r to (runnerUpFar && mutual)
    }

    private fun aspect() = setup?.tableAspect ?: 1f

    /**
     * Applies one tracker event to [cards]; returns whether anything changed. [pending] are the
     * other tracks that appeared in the same frame and are not applied yet.
     */
    private fun onTrackEvent(e: TrackEvent, pending: List<TrackEvent.Appeared> = emptyList()): Boolean = when (e) {
        is TrackEvent.Appeared -> {
            val reach = trackerCfg.relinkFactor * e.longSide
            fun nearest(statuses: Set<TrackStatus>) = cards.values
                .filter { it.status in statuses && !it.ignored && it.card != null }
                .map { it to dist(it, e.center) }
                .filter { it.second < reach }
                .minByOrNull { it.second }?.first
            longSides[e.id] = e.longSide
            val fresh = TableCard(e.id, e.side, e.center.x, e.center.y, detectedRested = e.rested)
            val restoring = restoringFor(e, pending)
            cards[e.id] = when {
                restoring == null -> fresh.copy(suggestedLink = nearest(setOf(TrackStatus.LOST, TrackStatus.HIDDEN))?.trackId)
                restoring.second -> {
                    val r = restoring.first
                    cards.remove(r.trackId)
                    restoreDeadlines.remove(r.trackId)
                    renameInUndo(r.trackId, e.id)
                    fresh.withStatsFrom(r)
                }
                else -> fresh.copy(suggestedLink = restoring.first.trackId)
            }
            true
        }
        is TrackEvent.Moved -> updateCard(e.id) { it.copy(x = e.center.x, y = e.center.y) }
        is TrackEvent.RestedChanged -> updateCard(e.id) { it.copy(detectedRested = e.rested) }
        is TrackEvent.Lost -> {
            val c = cards[e.id]
            when {
                c == null -> false
                c.card == null || c.ignored -> { cards.remove(e.id); true }
                else -> {
                    val lost = c.copy(status = TrackStatus.LOST)
                    cards[e.id] = lost
                    suggestionHolderFor(lost)?.let { cards[it.trackId] = it.copy(suggestedLink = e.id) }
                    true
                }
            }
        }
    }

    private inline fun updateCard(id: Int, f: (TableCard) -> TableCard): Boolean {
        val c = cards[id] ?: return false
        val n = f(c)
        if (n == c) return false
        cards[id] = n
        return true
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
                val name = cleanName(cmd.name, MAX_CUSTOM_NAME)
                if (cmd.ap < 0 || cmd.hp < 1) fail("invalid stats")
                val def = CardDef(
                    id = "custom-${c.trackId}-${++customSeq}",
                    name = name,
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
                val newDamage = total(c.damage + step(cmd.delta)).coerceAtLeast(0)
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
                val old = if (cmd.permanent) c.permBuff else c.turnBuff
                val new = Buff(total(old.ap + step(cmd.ap)), total(old.hp + step(cmd.hp)))
                if (new == old) fail("no change")
                val ap = new.ap - old.ap
                val hp = new.hp - old.hp
                val parts = buildList {
                    if (ap != 0) add("${fmt(ap)} AP")
                    if (hp != 0) add("${fmt(hp)} HP")
                }.joinToString(" ")
                val text = "${name(c)} $parts " + if (cmd.permanent) "permanently" else "this turn"
                commit(who, text, listOf(c.trackId)) {
                    cards[c.trackId] = if (cmd.permanent) c.copy(permBuff = new) else c.copy(turnBuff = new)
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
                tracker?.forget(c.trackId)
            }
            is Command.ConfirmRemoved -> {
                val c = get(cmd.trackId)
                commit(who, "removed ${name(c)}", listOf(c.trackId) + suggesting(c.trackId)) {
                    cards.remove(c.trackId)
                }
                tracker?.forget(c.trackId)
            }
            is Command.KeepHidden -> {
                val c = get(cmd.trackId)
                if (c.status != TrackStatus.LOST) fail("track ${c.trackId} is not lost")
                val hidden = c.copy(status = TrackStatus.HIDDEN)
                val holder = suggestionHolderFor(hidden)
                commit(who, "kept ${name(c)}", listOfNotNull(c.trackId, holder?.trackId)) {
                    cards[c.trackId] = hidden
                    if (holder != null) cards[holder.trackId] = holder.copy(suggestedLink = c.trackId)
                }
            }
            is Command.LinkLost -> {
                val lost = get(cmd.lostTrackId)
                val new = get(cmd.newTrackId)
                if (lost.trackId == new.trackId) fail("cannot link a card to itself")
                if (new.card != null || new.ignored) fail("track ${new.trackId} is already a known card")
                if (lost.status !in setOf(TrackStatus.LOST, TrackStatus.HIDDEN, TrackStatus.RESTORING)) {
                    fail("track ${lost.trackId} is not lost")
                }
                val ids = (listOf(new.trackId, lost.trackId) + suggesting(lost.trackId)).distinct()
                commit(who, "re-linked ${name(lost)}", ids, keepStatus = true) {
                    cards[new.trackId] = new.withStatsFrom(lost).copy(suggestedLink = null)
                    cards.remove(lost.trackId)
                }
                tracker?.forget(lost.trackId)
            }
            is Command.EndTurn -> {
                if (cmd.expectedTurn != null && cmd.expectedTurn != turn) fail("turn already ended")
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
                    // A gone unidentified card has nothing worth restoring: bringing it back would
                    // leave an untracked "?" ghost.
                    else if (cur == null && b.card == null) continue
                    else cards[id] = if (cur != null) {
                        // Undoing "Still here" makes the card LOST again, so its prompt returns.
                        val status = if (b.status == TrackStatus.LOST && cur.status == TrackStatus.HIDDEN) {
                            TrackStatus.LOST
                        } else cur.status
                        b.copy(x = cur.x, y = cur.y, status = status, detectedRested = cur.detectedRested)
                    } else b.copy(status = if (e.keepStatus) reinsertedStatus(b.status) else TrackStatus.HIDDEN)
                }
                turn = e.turn
                turnNumber = e.turnNumber
                addLog(who, "$who: undid “${e.label}”")
                bump()
            }
            Command.NewGame -> {
                for ((id, c) in cards.entries.toList()) {
                    if (c.status != TrackStatus.VISIBLE) { cards.remove(id); tracker?.forget(id) }
                    else cards[id] = TableCard(c.trackId, c.side, c.x, c.y, c.status, c.detectedRested)
                }
                longSides.keys.retainAll(cards.keys)
                undo.clear()
                log.clear()
                turn = Side.A
                turnNumber = 1
                bump()
            }
            is Command.RenameSide -> {
                val n = cleanName(cmd.name, MAX_SIDE_NAME)
                val old = sideNames.getValue(cmd.side)
                sideNames[cmd.side] = n
                addLog(who, "$who: renamed $old to $n")
                bump()
            }
        }
    }

    /**
     * Status of a card an undone LinkLost puts back: LOST or HIDDEN as it was (a RESTORING card's
     * window is over, so it comes back LOST). A live track still wins: see [reviveLiveTracks].
     */
    private fun reinsertedStatus(s: TrackStatus) = if (s == TrackStatus.HIDDEN) TrackStatus.HIDDEN else TrackStatus.LOST

    private fun identifyText(c: TableCard, def: CardDef) =
        if (c.card == null) "identified ${def.name}" else "changed ${name(c)} to ${def.name}"
}
