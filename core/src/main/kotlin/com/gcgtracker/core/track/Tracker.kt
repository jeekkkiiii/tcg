package com.gcgtracker.core.track

import com.gcgtracker.core.game.Side

data class TrackerConfig(
    val confirmFrames: Int = 3,
    val graceMs: Long = 3000,
    val restFrames: Int = 3,
    val matchFactor: Float = 0.6f,
    val relinkFactor: Float = 1.5f,
)

sealed interface TrackEvent {
    data class Appeared(val id: Int, val side: Side, val center: Pt, val rested: Boolean, val longSide: Float) : TrackEvent
    data class Moved(val id: Int, val center: Pt) : TrackEvent
    data class RestedChanged(val id: Int, val rested: Boolean) : TrackEvent
    data class Lost(val id: Int) : TrackEvent
}

/** Rested = the long axis lies within 45°..135° (any angle is folded into 0..180 first). */
internal fun isRestedAngle(deg: Float): Boolean {
    val d = ((deg % 180f) + 180f) % 180f
    return d in 45f..135f
}

/**
 * Turns per-frame [Detection]s into stable card identities.
 *
 * - Detections outside both zones are dropped.
 * - All distances are in table-height units (see [tableDist]), like [Detection.longSide].
 * - Detections are matched to live tracks greedily by ascending distance over all pairs.
 *   A pair qualifies when the distance is below `matchFactor × track.longSide`. Distance is
 *   measured from the track's last *observed* center, not its smoothed one: the smoothed center
 *   lags a moving card, and with neighbours ~1.2 short sides apart that lag lets one card's
 *   detection end up closer to its neighbour's track.
 * - New tracks are tentative until matched in `confirmFrames` consecutive frames; a tentative
 *   track missing from any frame is discarded. Confirmed tracks survive `graceMs` unseen, then
 *   emit [TrackEvent.Lost] once and are dropped.
 * - Center and long side are smoothed with an EMA (α 0.5). [TrackEvent.Moved] is emitted when
 *   the smoothed center is more than 0.01 (table-height units) from the last reported center.
 * - Rested flips only after `restFrames` consecutive frames that disagree with the current state.
 *
 * Not thread-safe; [GameSession] calls it under its lock.
 */
class Tracker(
    private val setup: TableSetup,
    val cfg: TrackerConfig = TrackerConfig(),
    firstId: Int = 1,
) {
    private class Track(d: Detection) {
        var id = 0 // assigned on confirmation
        var confirmed = false
        var hits = 1
        var lastSeenMs = 0L
        var observed = d.center
        var center = d.center
        var longSide = d.longSide
        var reported = d.center
        var rested = isRestedAngle(d.longAxisDeg)
        var restStreak = 0
    }

    private val tracks = mutableListOf<Track>()

    /** The id the next confirmed track will get. */
    var nextId: Int = firstId
        private set

    fun update(dets: List<Detection>, nowMs: Long): List<TrackEvent> {
        val events = mutableListOf<TrackEvent>()
        val inZone = dets.filter { setup.zoneA.contains(it.center) || setup.zoneB.contains(it.center) }

        val pairs = buildList {
            for (t in tracks) for ((j, d) in inZone.withIndex()) {
                val dist = setup.dist(t.observed, d.center)
                if (dist < cfg.matchFactor * t.longSide) add(Triple(dist, t, j))
            }
        }.sortedBy { it.first }
        val matched = HashMap<Track, Detection>()
        val usedDets = HashSet<Int>()
        for ((_, t, j) in pairs) {
            if (t in matched || j in usedDets) continue
            matched[t] = inZone[j]
            usedDets += j
        }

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
            val t = Track(d).also { it.lastSeenMs = nowMs }
            tracks += t
            maybeConfirm(t, events)
        }
        return events
    }

    private fun observe(t: Track, d: Detection, nowMs: Long, events: MutableList<TrackEvent>) {
        t.lastSeenMs = nowMs
        t.observed = d.center
        t.center = Pt(ema(t.center.x, d.center.x), ema(t.center.y, d.center.y))
        t.longSide = ema(t.longSide, d.longSide)

        val raw = isRestedAngle(d.longAxisDeg)
        var restedFlipped = false
        if (raw != t.rested) {
            if (++t.restStreak >= cfg.restFrames) {
                t.rested = raw
                t.restStreak = 0
                restedFlipped = true
            }
        } else {
            t.restStreak = 0
        }

        if (!t.confirmed) {
            t.hits++
            maybeConfirm(t, events)
            return
        }
        if (setup.dist(t.center, t.reported) > MOVE_EPS) {
            t.reported = t.center
            events += TrackEvent.Moved(t.id, t.center)
        }
        if (restedFlipped) events += TrackEvent.RestedChanged(t.id, t.rested)
    }

    private fun maybeConfirm(t: Track, events: MutableList<TrackEvent>) {
        if (t.hits < cfg.confirmFrames) return
        t.confirmed = true
        t.id = nextId++
        t.reported = t.center
        events += TrackEvent.Appeared(t.id, sideOf(t.center), t.center, t.rested, t.longSide)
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
    }
}
