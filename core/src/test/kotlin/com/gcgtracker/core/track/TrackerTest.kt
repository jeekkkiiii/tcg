package com.gcgtracker.core.track

import com.gcgtracker.core.game.Side
import com.gcgtracker.core.track.TrackEvent.Appeared
import com.gcgtracker.core.track.TrackEvent.Lost
import com.gcgtracker.core.track.TrackEvent.Moved
import com.gcgtracker.core.track.TrackEvent.RestedChanged
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Zone B is the far half (y small), zone A the near half (y → 1 is the tablet's edge).
 * Aspect 1.6: a horizontal step of dx is 1.6 × dx in table-height units.
 */
val testSetup = TableSetup(
    corners = listOf(Pt(0f, 0f), Pt(1000f, 0f), Pt(1000f, 700f), Pt(0f, 700f)),
    zoneA = ZoneRect(0f, .55f, 1f, 1f),
    zoneB = ZoneRect(0f, 0f, 1f, .45f),
    tableAspect = 1.6f,
)

/** The tablet at the end of the table: zone A the left half, zone B the right half. */
val endSetup = testSetup.copy(
    zoneA = ZoneRect(.03f, .03f, .47f, .97f),
    zoneB = ZoneRect(.53f, .03f, .97f, .97f),
    view = TableView.TABLE_END,
)

fun det(x: Float, y: Float, deg: Float = 0f) = Detection(Pt(x, y), .08f, .057f, deg)

/** Feeds frames 100 ms apart. */
class Frames(val tracker: Tracker = Tracker(testSetup), var now: Long = 0L) {
    fun step(vararg d: Detection): List<TrackEvent> = step(d.toList())
    fun step(d: List<Detection>): List<TrackEvent> = tracker.update(d, now).also { now += 100 }
}

class TrackerTest {
    private fun Frames.confirm(vararg d: Detection): List<Appeared> {
        val all = (1..3).flatMap { step(*d) }
        return all.filterIsInstance<Appeared>().also { assertEquals(d.size, it.size, "$all") }
    }

    @Test fun confirmsAfterThreeFrames() {
        val f = Frames()
        assertEquals(emptyList(), f.step(det(.5f, .8f)))
        assertEquals(emptyList(), f.step(det(.5f, .8f)))
        val ev = f.step(det(.5f, .8f))
        assertEquals(1, ev.size, "$ev")
        val a = ev.single() as Appeared
        assertEquals(Side.A, a.side)
        assertEquals(.5f, a.center.x, 1e-4f)
        assertEquals(.8f, a.center.y, 1e-4f)
        assertEquals(false, a.rested)
        assertEquals(.08f, a.longSide, 1e-4f)
        assertEquals(1, a.id)
    }

    @Test fun sideBForFarZone() {
        val f = Frames()
        val a = f.confirm(det(.5f, .2f)).single()
        assertEquals(Side.B, a.side)
    }

    @Test fun outsideZonesIgnored() {
        val f = Frames()
        repeat(10) { assertEquals(emptyList(), f.step(det(.5f, .5f))) }
    }

    @Test fun tentativeTrackMissingAFrameIsDiscarded() {
        val f = Frames()
        f.step(det(.5f, .8f)); f.step(det(.5f, .8f))
        assertEquals(emptyList(), f.step())
        assertEquals(emptyList(), f.step(det(.5f, .8f)))
        assertEquals(emptyList(), f.step(det(.5f, .8f)))
        assertEquals(1, f.step(det(.5f, .8f)).filterIsInstance<Appeared>().size)
    }

    @Test fun handSweepCausesNoLossOrGhosts() {
        val f = Frames()
        val cards = listOf(det(.3f, .8f), det(.5f, .8f), det(.7f, .2f))
        val ids = f.confirm(*cards.toTypedArray()).map { it.id }.toSet()
        assertEquals(3, ids.size)
        repeat(3) { assertEquals(emptyList(), f.step(cards)) }

        val during = mutableListOf<TrackEvent>()
        repeat(20) { i ->
            // The hand itself is detected as a card-like blob for 2 frames, away from the cards.
            during += if (i == 9 || i == 10) f.step(det(.9f, .65f)) else f.step()
        }
        assertEquals(emptyList(), during)

        val after = (1..5).flatMap { f.step(cards.map { it.copy(center = Pt(it.center.x + .005f, it.center.y)) }) }
        assertTrue(after.all { it is Moved }, "$after")
        assertTrue(after.all { (it as Moved).id in ids }, "$after")
        // ...and the tracks stay alive long after the grace period would have run out.
        repeat(40) { assertTrue(f.step(cards).none { it is Lost || it is Appeared }) }
    }

    @Test fun lostAfterGrace() {
        val f = Frames()
        val id = f.confirm(det(.5f, .8f)).single().id
        // last seen at t=200; now 300. Grace runs out after t = 3200.
        while (f.now <= 3200) assertEquals(emptyList(), f.step(), "t=${f.now}")
        assertEquals(3300, f.now)
        assertEquals(listOf<TrackEvent>(Lost(id)), f.step())
        repeat(50) { assertEquals(emptyList(), f.step()) }
    }

    @Test fun seenAgainWithinGraceKeepsId() {
        val f = Frames()
        val id = f.confirm(det(.5f, .8f)).single().id
        repeat(25) { f.step() }
        assertEquals(emptyList(), f.step(det(.5f, .8f)))
        val ev = f.step(det(.525f, .8f)) // .04 table-height units < .6 × .08
        val m = ev.single() as Moved
        assertEquals(id, m.id)
        assertEquals(.5125f, m.center.x, 1e-4f)
    }

    @Test fun adjacentCardsKeepIdentity() {
        val f = Frames()
        val (a, b) = f.confirm(det(.40f, .8f), det(.47f, .8f)).sortedBy { it.center.x }
        val last = mutableMapOf(a.id to a.center.x, b.id to b.center.x)
        fun record(ev: List<TrackEvent>) {
            assertTrue(ev.none { it is Appeared || it is Lost }, "$ev")
            ev.filterIsInstance<Moved>().forEach { last[it.id] = it.center.x }
        }
        for (i in 1..10) record(f.step(det(.40f + .02f * i, .8f), det(.47f + .02f * i, .8f)))
        repeat(5) { record(f.step(det(.60f, .8f), det(.67f, .8f))) }
        assertTrue(abs(last.getValue(a.id) - .60f) < .015f, "a ended at ${last[a.id]}")
        assertTrue(abs(last.getValue(b.id) - .67f) < .015f, "b ended at ${last[b.id]}")
    }

    @Test fun adjacentCardsKeepIdentityAtTableHeightSpacing() {
        // .045 in x at aspect 1.6 = .072 table-height units ≈ 1.26 short sides (.057).
        val f = Frames()
        val (a, b) = f.confirm(det(.40f, .8f), det(.445f, .8f)).sortedBy { it.center.x }
        val last = mutableMapOf(a.id to a.center.x, b.id to b.center.x)
        fun record(ev: List<TrackEvent>) {
            assertTrue(ev.none { it is Appeared || it is Lost }, "$ev")
            ev.filterIsInstance<Moved>().forEach { last[it.id] = it.center.x }
        }
        for (i in 1..10) record(f.step(det(.40f + .02f * i, .8f), det(.445f + .02f * i, .8f)))
        repeat(5) { record(f.step(det(.60f, .8f), det(.645f, .8f))) }
        assertTrue(abs(last.getValue(a.id) - .60f) < .015f, "a ended at ${last[a.id]}")
        assertTrue(abs(last.getValue(b.id) - .645f) < .015f, "b ended at ${last[b.id]}")
    }

    @Test fun spuriousDetectionDoesNotStealFastMovingCard() {
        val f = Frames()
        val id = f.confirm(det(.3f, .8f)).single().id
        val ev = mutableListOf<TrackEvent>()
        var x = .3f
        for (i in 1..12) {
            x += .02f
            // Frame 5: a one-frame blob of card size sits just where the card is heading.
            ev += if (i == 5) f.step(det(x, .8f), det(x + .03f, .8f)) else f.step(det(x, .8f))
        }
        repeat(40) { ev += f.step(det(x, .8f)) }
        assertTrue(ev.none { it is Appeared || it is Lost }, "$ev")
        assertTrue(ev.filterIsInstance<Moved>().all { it.id == id }, "$ev")
    }

    @Test fun differentSizedBlobNearCoveredCardIsNotMatched() {
        val f = Frames()
        val id = f.confirm(det(.5f, .8f)).single().id
        repeat(5) { assertEquals(emptyList(), f.step()) }
        val hand = Detection(Pt(.52f, .8f), .2f, .15f, 0f) // .032 away: close enough to match by distance alone
        repeat(2) { assertEquals(emptyList(), f.step(hand), "the hand must not drag the covered card") }
        repeat(5) { assertEquals(emptyList(), f.step()) }
        assertEquals(emptyList(), (1..5).flatMap { f.step(det(.5f, .8f)) })
        val moved = f.step(det(.525f, .8f))
        assertEquals(listOf(id), moved.map { (it as Moved).id })
    }

    @Test fun restedDeadBandIgnoresDiagonalNoise() {
        val upright = Frames()
        val id = upright.confirm(det(.5f, .8f)).single().id
        val noise = listOf(40f, 50f, 45f, 42f, 48f, 44f, 46f, 41f, 49f, 45f)
        repeat(3) { noise.forEach { d -> assertEquals(emptyList(), upright.step(det(.5f, .8f, d)), "deg $d") } }
        // Still needs restFrames frames clearly sideways.
        assertEquals(emptyList(), upright.step(det(.5f, .8f, 56f)))
        assertEquals(emptyList(), upright.step(det(.5f, .8f, 56f)))
        assertEquals(listOf<TrackEvent>(RestedChanged(id, true)), upright.step(det(.5f, .8f, 56f)))

        val rested = Frames()
        val rid = rested.confirm(det(.5f, .8f, 90f)).single().also { assertTrue(it.rested) }.id
        repeat(3) { noise.forEach { d -> assertEquals(emptyList(), rested.step(det(.5f, .8f, d + 90f)), "deg ${d + 90}") } }
        // A dead-band frame breaks a run of upright frames.
        rested.step(det(.5f, .8f, 20f)); rested.step(det(.5f, .8f, 20f))
        assertEquals(emptyList(), rested.step(det(.5f, .8f, 40f)))
        assertEquals(emptyList(), rested.step(det(.5f, .8f, 20f)))
        assertEquals(emptyList(), rested.step(det(.5f, .8f, 160f)))
        assertEquals(listOf<TrackEvent>(RestedChanged(rid, false)), rested.step(det(.5f, .8f, 20f)))
    }

    @Test fun endViewRotatesRestedAxis() {
        // Tablet at the end of the table: players sit left and right, so a card pointing across
        // the table (90°) is upright and one pointing at the tablet (0°) is rested.
        val end = Frames(Tracker(endSetup))
        val up = end.confirm(det(.25f, .5f, 90f)).single()
        assertEquals(false, up.rested)
        assertEquals(Side.A, up.side)
        val r = Frames(Tracker(endSetup)).confirm(det(.75f, .5f, 0f)).single()
        assertEquals(true, r.rested)
        assertEquals(Side.B, r.side)

        // The dead band is rotated with the axis: diagonal noise around 45° does not flip an
        // upright card, ±5° noise around 90° keeps it upright, and 0° frames rest it.
        val diagonal = listOf(40f, 50f, 45f, 42f, 48f, 44f, 46f, 41f, 49f, 45f)
        repeat(3) { diagonal.forEach { d -> assertEquals(emptyList(), end.step(det(.25f, .5f, d)), "deg $d") } }
        listOf(85f, 95f, 90f, 87f, 93f).forEach { d -> assertEquals(emptyList(), end.step(det(.25f, .5f, d)), "deg $d") }
        assertEquals(emptyList(), end.step(det(.25f, .5f, 0f)))
        assertEquals(emptyList(), end.step(det(.25f, .5f, 0f)))
        assertEquals(listOf<TrackEvent>(RestedChanged(up.id, true)), end.step(det(.25f, .5f, 0f)))
        // ...and back: 90° frames stand it up again.
        assertEquals(emptyList(), end.step(det(.25f, .5f, 90f)))
        assertEquals(emptyList(), end.step(det(.25f, .5f, 90f)))
        assertEquals(listOf<TrackEvent>(RestedChanged(up.id, false)), end.step(det(.25f, .5f, 90f)))
    }

    @Test fun restedNeedsStableFrames() {
        val f = Frames()
        val id = f.confirm(det(.5f, .8f)).single().id
        assertTrue(f.step(det(.5f, .8f, 90f)).none { it is RestedChanged })
        assertTrue(f.step(det(.5f, .8f, 90f)).none { it is RestedChanged })
        assertEquals(listOf<TrackEvent>(RestedChanged(id, true)), f.step(det(.5f, .8f, 90f)))
        // One noisy frame does not flip it back.
        assertEquals(emptyList(), f.step(det(.5f, .8f, 10f)))
        assertEquals(emptyList(), f.step(det(.5f, .8f, 88f)))
        assertEquals(emptyList(), f.step(det(.5f, .8f, 0f)))
        assertEquals(emptyList(), f.step(det(.5f, .8f, 0f)))
        assertEquals(listOf<TrackEvent>(RestedChanged(id, false)), f.step(det(.5f, .8f, 0f)))
    }

    @Test fun restedAtConfirmationIsReportedInAppeared() {
        val f = Frames()
        assertEquals(true, f.confirm(det(.5f, .8f, 92f)).single().rested)
        val g = Frames()
        assertEquals(true, g.confirm(det(.5f, .8f, -88f)).single().rested) // same axis as 92°
    }

    @Test fun pilotTuckedUnderKeepsTrack() {
        val f = Frames()
        f.confirm(det(.5f, .8f))
        val bigger = Detection(Pt(.5f, .808f), .088f, .064f, 0f) // larger and nudged toward the player
        repeat(10) {
            val ev = f.step(bigger)
            assertTrue(ev.none { it is Lost || it is Appeared }, "$ev")
        }
        repeat(40) { assertTrue(f.step(bigger).none { it is Lost || it is Appeared }) }
    }

    @Test fun overlappingZonesPickNearerCenter() {
        val setup = testSetup.copy(zoneA = ZoneRect(0f, .4f, 1f, 1f), zoneB = ZoneRect(0f, 0f, 1f, .6f))
        val f = Frames(Tracker(setup))
        val (low, high) = f.confirm(det(.2f, .58f), det(.8f, .42f)).sortedBy { it.center.y }
        assertEquals(Side.B, low.side)  // y .42: zone B center .3, zone A center .7
        assertEquals(Side.A, high.side) // y .58
    }

    @Test fun horizontalDistanceIsScaledByAspect() {
        val f = Frames()
        val first = f.confirm(det(.5f, .8f)).single().id
        // The first card is briefly covered; a second card lands .04 to its right. Unscaled that is
        // .04 < .048 and would be taken for the first card; at aspect 1.6 it is .064, a new card.
        val ev = (1..3).flatMap { f.step(det(.54f, .8f)) }
        val second = ev.filterIsInstance<Appeared>().single()
        assertTrue(second.id != first)
        assertTrue(ev.none { it is Moved }, "the first card must not be dragged: $ev")
        repeat(40) { assertTrue(f.step(det(.5f, .8f), det(.54f, .8f)).none { it is Lost || it is Appeared }) }
    }

    @Test fun verticalDistanceIsNotScaled() {
        val f = Frames()
        val id = f.confirm(det(.5f, .8f)).single().id
        val ev = f.step(det(.5f, .84f)) // .04 < .048: the same card, moved
        assertEquals(listOf(id), ev.filterIsInstance<Moved>().map { it.id })
        assertTrue(ev.none { it is Appeared })
    }

    @Test fun idsStartAtFirstIdAndIncrease() {
        val f = Frames(Tracker(testSetup, TrackerConfig(), firstId = 42))
        val first = f.confirm(det(.2f, .8f)).single().id
        val second = (1..3).flatMap { f.step(det(.2f, .8f), det(.6f, .8f)) }.filterIsInstance<Appeared>().single().id
        assertEquals(42, first)
        assertEquals(43, second)
    }

    @Test fun liveIdsAreConfirmedTracksWithinGrace() {
        val f = Frames()
        assertEquals(emptySet(), f.tracker.liveIds())
        f.step(det(.5f, .8f))
        assertEquals(emptySet(), f.tracker.liveIds(), "tentative tracks are not live")
        val id = f.confirm(det(.5f, .8f), det(.2f, .2f)).first { it.center.x > .4f }.id
        assertTrue(id in f.tracker.liveIds())
        assertEquals(2, f.tracker.liveIds().size)
        repeat(5) { f.step(det(.2f, .2f)) } // within grace: still live
        assertTrue(id in f.tracker.liveIds())
        assertEquals(.5f, f.tracker.live().getValue(id).center.x, 1e-3f)
        repeat(30) { f.step(det(.2f, .2f)) } // past grace: dropped
        assertEquals(1, f.tracker.liveIds().size)
        assertTrue(id !in f.tracker.liveIds())
    }

    // ---- within-grace relink ----

    @Test fun cardLiftedAndPutBackNearbyKeepsItsId() {
        val f = Frames()
        val id = f.confirm(det(.5f, .8f)).single().id
        repeat(10) { assertEquals(emptyList(), f.step()) } // lifted for 1 s
        // Put back .06 away: beyond match reach (.048), within relink reach (1.5 × .08).
        val ev = (1..3).flatMap { f.step(det(.5f, .74f)) }
        assertTrue(ev.none { it is Appeared || it is Lost }, "$ev")
        val m = ev.filterIsInstance<Moved>().single()
        assertEquals(id, m.id)
        assertEquals(.74f, m.center.y, 1e-4f)
        assertEquals(setOf(id), f.tracker.liveIds())
        repeat(40) { assertTrue(f.step(det(.5f, .74f)).none { it is Lost || it is Appeared }) }
    }

    @Test fun ambiguousMissingCardsAreNotHandedOver() {
        val f = Frames()
        val (a, b) = f.confirm(det(.45f, .8f), det(.55f, .8f)).map { it.id }
        repeat(10) { f.step() } // both lifted
        // A card lands between them: .08 from each.
        val ev = (1..3).flatMap { f.step(det(.5f, .8f)) }
        val n = ev.filterIsInstance<Appeared>().single().id
        assertTrue(n != a && n != b)
        assertTrue(ev.none { it is Moved }, "$ev")
        val later = (1..40).flatMap { f.step(det(.5f, .8f)) }
        assertEquals(setOf(a, b), later.filterIsInstance<Lost>().map { it.id }.toSet())
    }

    @Test fun differentSizedBlobDoesNotTakeOverAMissingCard() {
        val f = Frames()
        val id = f.confirm(det(.5f, .8f)).single().id
        repeat(10) { f.step() }
        val big = Detection(Pt(.5f, .74f), .11f, .08f, 0f) // 1.375 × the card: outside the size gate
        val ev = (1..3).flatMap { f.step(big) }
        assertTrue(ev.filterIsInstance<Appeared>().single().id != id, "$ev")
        assertTrue(ev.none { it is Moved }, "$ev")
    }

    @Test fun forgottenTrackIsNeverContinued() {
        val f = Frames()
        val id = f.confirm(det(.5f, .8f)).single().id
        f.tracker.forget(id) // e.g. its card was removed or ignored
        repeat(10) { f.step() }
        val ev = (1..3).flatMap { f.step(det(.5f, .74f)) }
        assertTrue(ev.filterIsInstance<Appeared>().single().id != id, "$ev")
        assertTrue(ev.none { it is Moved }, "$ev")
    }

    @Test fun handOverOnlyWhereTheCallerAllowsIt() {
        val t = Tracker(testSetup)
        var now = 0L
        fun step(vararg d: Detection) = t.update(d.toList(), now) { false }.also { now += 100 }
        val id = (1..3).flatMap { step(det(.5f, .8f)) }.filterIsInstance<Appeared>().single().id
        repeat(10) { step() }
        val ev = (1..3).flatMap { step(det(.5f, .74f)) }
        assertTrue(ev.filterIsInstance<Appeared>().single().id != id, "$ev")
        assertTrue(ev.none { it is Moved }, "$ev")
    }

    @Test fun nearerCardSeenSinceTheLossBlocksHandOver() {
        val f = Frames()
        val a = f.confirm(det(.5f, .8f)).single().id
        // Put back .06 away within 100 ms (under the lift gap): a new track.
        val b = (1..3).flatMap { f.step(det(.5f, .74f)) }.filterIsInstance<Appeared>().single().id
        repeat(10) { f.step(det(.5f, .74f)) }
        // A different card lands .07 from where the first one was, farther than the new track.
        val ev = (1..3).flatMap { f.step(det(.5f, .74f), det(.5f, .87f)) }
        val c = ev.filterIsInstance<Appeared>().single().id
        assertTrue(c != a && c != b, "$ev")
        assertTrue(ev.none { it is Moved && it.id == a }, "$ev")
    }
}
