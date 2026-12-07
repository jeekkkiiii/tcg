package com.gcgtracker.core.track

import com.gcgtracker.core.game.Side

data class TrackerConfig(
    val confirmFrames: Int = 3,
    val graceMs: Long = 3000,
    val restFrames: Int = 3,
    val matchFactor: Float = 0.6f,
    val relinkFactor: Float = 1.5f,
    /**
     * A new track can take over a missing track's id only if the missing track had already been
     * unseen this long when the new one was first seen: a lifted card leaves a gap, while a card
     * covered just as another is laid beside it does not.
     */
    val relinkGapMs: Long = 300,
)

/** A confirmed track the tracker still follows: its last reported center and restedness. */
data class LiveTrack(val center: Pt, val rested: Boolean)

sealed interface TrackEvent {
    data class Appeared(val id: Int, val side: Side, val center: Pt, val rested: Boolean, val longSide: Float) : TrackEvent
    data class Moved(val id: Int, val center: Pt) : TrackEvent
    data class RestedChanged(val id: Int, val rested: Boolean) : TrackEvent
    data class Lost(val id: Int) : TrackEvent
}

private fun fold(deg: Float) = ((deg % 180f) + 180f) % 180f

/**
 * The long-axis angle measured from the upright direction for [view]: as is for
 * [TableView.PLAYER_SIDE] (players near and far, so vertical is upright), and turned by 90° for
 * [TableView.TABLE_END] (players left and right, so horizontal is upright). Folded into 0..180.
 */
private fun fromUpright(deg: Float, view: TableView) = when (view) {
    TableView.PLAYER_SIDE -> fold(deg)
    TableView.TABLE_END -> fold(deg + 90f)
}

/**
 * What one frame's long-axis angle says about restedness, with a dead band around the diagonals:
 * true (sideways) for 55°..125° from upright, false (upright) below 35° or above 145°, null in
 * between. The angle is taken from the upright direction for [view] (see [fromUpright]).
 */
internal fun restVote(deg: Float, view: TableView): Boolean? {
    val d = fromUpright(deg, view)
    return when {
        d in 55f..125f -> true
        d < 35f || d > 145f -> false
        else -> null
    }
}

/** Initial state for a new track: the vote, or the nearer side of 45°/135° inside the dead band. */
private fun initialRested(deg: Float, view: TableView) = restVote(deg, view) ?: (fromUpright(deg, view) in 45f..135f)

/**
 * Turns per-frame [Detection]s into stable card identities.
 *
 * - Detections outside both zones are dropped.
 * - All distances are in table-height units (see [tableDist]), like [Detection.longSide].
 * - Detections are matched to live tracks greedily by ascending distance over all pairs.
 *   A pair qualifies when the distance is below `matchFactor × track.longSide`. Distance is
 *   measured from the track's last *observed* center, not its smoothed one: the smoothed center
 *   lags a moving card, and with neighbours ~1.2 short sides apart that lag lets one card's
 *   detection end up closer to its neighbour's track. Matching runs in two passes: confirmed
 *   tracks first, then tentative tracks on the detections left over, so a one-frame blob can
 *   never take a real card's detection away from it. A pair is also rejected when
 *   `detection.longSide / track.longSide` is outside 0.75..1.35 (a hand is not a card).
 * - New tracks are tentative until matched in `confirmFrames` consecutive frames; a tentative
 *   track missing from any frame is discarded. Confirmed tracks survive `graceMs` unseen, then
 *   emit [TrackEvent.Lost] once and are dropped.
 * - Within-grace relink: when a tentative track confirms within `relinkFactor × longSide` of the
 *   last observed center of a confirmed track that is missing (unseen this frame, still within
 *   grace, and already unseen for `relinkGapMs` when the new track was first seen), it takes over
 *   that track's id instead of appearing: [TrackEvent.Moved] (and [TrackEvent.RestedChanged] if
 *   needed) is emitted, never Appeared or Lost. Only when unambiguous: the size ratio passes the
 *   size gate, every other missing track is at least twice as far, and no other track confirming
 *   in the same frame, or confirmed since the missing track was last seen, is within twice the
 *   distance of the missing one. Never for an id passed to [forget] or refused by the caller.
 * - Center and long side are smoothed with an EMA (α 0.5). [TrackEvent.Moved] is emitted when
 *   the smoothed center is more than 0.01 (table-height units) from the last reported center.
 * - Rested flips only after `restFrames` consecutive frames that clearly disagree with the current
 *   state (see [restVote]); a dead-band frame breaks the run. Upright follows [TableSetup.view]:
 *   a vertical long axis for [TableView.PLAYER_SIDE], a horizontal one for [TableView.TABLE_END].
 *
 * Not thread-safe; [GameSession] calls it under its lock.
 */
class Tracker(
    private val setup: TableSetup,
    val cfg: TrackerConfig = TrackerConfig(),
    firstId: Int = 1,
) {
    private class Track(d: Detection, view: TableView) {
        var id = 0 // assigned on confirmation
        var confirmed = false
        var firstSeenMs = 0L
        var hits = 1
        var lastSeenMs = 0L
        var observed = d.center
        var center = d.center
        var longSide = d.longSide
        var reported = d.center
        var rested = initialRested(d.longAxisDeg, view)
        var restStreak = 0
    }

    private val tracks = mutableListOf<Track>()

    /** The id the next confirmed track will get. */
    var nextId: Int = firstId
        private set

    /**
     * Confirmed tracks still followed (seen within the grace period as of the last [update]),
     * by id. Tentative tracks are not included.
     */
    fun live(): Map<Int, LiveTrack> =
        tracks.filter { it.confirmed }.associate { it.id to LiveTrack(it.reported, it.rested) }

    fun liveIds(): Set<Int> = live().keys

    /** Ids no new track may continue (see [forget]). */
    private val forgotten = HashSet<Int>()

    /**
     * The caller no longer has a card for [id] (removed, ignored, merged away). The track is still
     * followed, so the physical card does not come back as a new one, but a new track will never
     * take over this id.
     */
    fun forget(id: Int) {
        forgotten += id
    }

    /**
     * Processes one frame. [canHandOver] is asked before a new track takes over a missing track's
     * id; when it says no, the new track appears with a fresh id instead.
     */
    fun update(dets: List<Detection>, nowMs: Long, canHandOver: (Int) -> Boolean = { true }): List<TrackEvent> {
        val events = mutableListOf<TrackEvent>()
        val inZone = dets.filter { setup.zoneA.contains(it.center) || setup.zoneB.contains(it.center) }

        val matched = HashMap<Track, Detection>()
        val usedDets = HashSet<Int>()
        for (confirmedPass in listOf(true, false)) {
            val pairs = buildList {
                for (t in tracks) {
                    if (t.confirmed != confirmedPass) continue
                    for ((j, d) in inZone.withIndex()) {
                        if (j in usedDets) continue
                        val ratio = d.longSide / t.longSide
                        if (ratio < MIN_SIZE_RATIO || ratio > MAX_SIZE_RATIO) continue
                        val dist = setup.dist(t.observed, d.center)
                        if (dist < cfg.matchFactor * t.longSide) add(Triple(dist, t, j))
                    }
                }
            }.sortedBy { it.first }
            for ((_, t, j) in pairs) {
                if (t in matched || j in usedDets) continue
                matched[t] = inZone[j]
                usedDets += j
            }
        }

        val missing = tracks.filter { it.confirmed && it !in matched && nowMs - it.lastSeenMs <= cfg.graceMs }
        val iter = tracks.iterator()
        while (iter.hasNext()) {
            val t = iter.next()
            val d = matched[t]
            if (d != null) {
                observe(t, d, nowMs, events)
            } else if (!t.confirmed) {
                iter.remove()
            } else if (nowMs - t.lastSeenMs > cfg.graceMs) {
                events += TrackEvent.Lost(t.id)
                iter.remove()
            }
        }

        for ((j, d) in inZone.withIndex()) {
            if (j in usedDets) continue
            tracks += Track(d, setup.view).also { it.lastSeenMs = nowMs; it.firstSeenMs = nowMs }
        }

        val confirming = tracks.filter { !it.confirmed && it.hits >= cfg.confirmFrames }
        val stillMissing = missing.toMutableList()
        for (t in confirming) {
            val m = handOverTarget(t, stillMissing, confirming)?.takeIf { it.id !in forgotten && canHandOver(it.id) }
            if (m == null) {
                confirm(t, events)
            } else {
                takeOver(t, m, events)
                stillMissing -= m
                tracks -= m
            }
        }
        return events
    }

    private fun observe(t: Track, d: Detection, nowMs: Long, events: MutableList<TrackEvent>) {
        t.lastSeenMs = nowMs
        t.observed = d.center
        t.center = Pt(ema(t.center.x, d.center.x), ema(t.center.y, d.center.y))
        t.longSide = ema(t.longSide, d.longSide)

        val vote = restVote(d.longAxisDeg, setup.view)
        var restedFlipped = false
        if (vote != null && vote != t.rested) {
            if (++t.restStreak >= cfg.restFrames) {
                t.rested = vote
                t.restStreak = 0
                restedFlipped = true
            }
        } else {
            t.restStreak = 0
        }

        if (!t.confirmed) {
            t.hits++
            return
        }
        if (setup.dist(t.center, t.reported) > MOVE_EPS) {
            t.reported = t.center
            events += TrackEvent.Moved(t.id, t.center)
        }
        if (restedFlipped) events += TrackEvent.RestedChanged(t.id, t.rested)
    }

    private fun confirm(t: Track, events: MutableList<TrackEvent>) {
        t.confirmed = true
        t.id = nextId++
        t.reported = t.center
        events += TrackEvent.Appeared(t.id, sideOf(t.center), t.center, t.rested, t.longSide)
    }

    /** The missing track [t] should take over (see the class doc), or null. */
    private fun handOverTarget(t: Track, missing: List<Track>, confirming: List<Track>): Track? {
        val ranked = missing.map { it to setup.dist(it.observed, t.center) }.sortedBy { it.second }
        val (m, d) = ranked.firstOrNull() ?: return null
        if (d >= cfg.relinkFactor * m.longSide) return null
        if (ranked.size > 1 && ranked[1].second < 2 * d) return null
        if (t.firstSeenMs - m.lastSeenMs < cfg.relinkGapMs) return null
        val ratio = t.longSide / m.longSide
        if (ratio < MIN_SIZE_RATIO || ratio > MAX_SIZE_RATIO) return null
        if (confirming.any { it !== t && setup.dist(m.observed, it.center) < 2 * d }) return null
        // A card that showed up since [m] went missing and lies about as near is as likely to be it.
        val sinceLoss = tracks.filter { it.confirmed && it !== m && it.firstSeenMs > m.lastSeenMs }
        if (sinceLoss.any { setup.dist(m.observed, it.observed) < 2 * d }) return null
        return m
    }

    /** Confirms [t] as the continuation of the missing track [m]: same id, reported as a move. */
    private fun takeOver(t: Track, m: Track, events: MutableList<TrackEvent>) {
        t.confirmed = true
        t.id = m.id
        t.reported = t.center
        events += TrackEvent.Moved(t.id, t.center)
        if (t.rested != m.rested) events += TrackEvent.RestedChanged(t.id, t.rested)
    }

    /** The zone containing [p]; if both or neither do, the one whose center is nearer. */
    private fun sideOf(p: Pt): Side {
        val inA = setup.zoneA.contains(p)
        val inB = setup.zoneB.contains(p)
        return when {
            inA && !inB -> Side.A
            inB && !inA -> Side.B
            setup.dist(p, setup.zoneA.center) <= setup.dist(p, setup.zoneB.center) -> Side.A
            else -> Side.B
        }
    }

    private fun ema(old: Float, new: Float) = old + ALPHA * (new - old)

    private companion object {
        const val ALPHA = 0.5f
        const val MOVE_EPS = 0.01f
        const val MIN_SIZE_RATIO = 0.75f
        const val MAX_SIZE_RATIO = 1.35f
    }
}
