package com.gcgtracker.vision

import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.ZoneRect
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CardDetectorTest {
    @BeforeTest fun load() = OpenCvLoader.loadForJvm()

    private fun detect(cards: List<SynthCard>, rgba: Boolean = false): List<Detection> {
        val frame = SyntheticTable.render(cards)
        if (rgba) Imgproc.cvtColor(frame, frame, Imgproc.COLOR_BGR2RGBA)
        val detector = CardDetector(testSetup)
        return detector.detect(frame).also { frame.release(); detector.release() }
    }

    private fun near(ds: List<Detection>, x: Float, y: Float, tol: Float): Detection {
        val d = ds.minByOrNull { hypot(it.center.x - x, it.center.y - y) }
        assertTrue(d != null && hypot(d.center.x - x, d.center.y - y) <= tol, "no detection within $tol of ($x, $y) in $ds")
        return d!!
    }

    /** Angular distance from upright, accounting for the 0..180 fold. */
    private fun tilt(d: Detection) = min(d.longAxisDeg, 180f - d.longAxisDeg)

    private fun assertCardSized(d: Detection) {
        assertTrue(abs(d.longSide - SyntheticTable.CARD_LONG) < 0.015f, "longSide $d")
        val ratio = d.shortSide / d.longSide
        assertTrue(abs(ratio - SyntheticTable.CARD_RATIO) < 0.06f, "ratio $ratio $d")
    }

    @Test fun detectsUprightAndRestedCards() {
        val cards = listOf(SynthCard(.3f, .8f, 0f), SynthCard(.6f, .8f, 90f), SynthCard(.4f, .2f, 0f), SynthCard(.7f, .2f, 0f))
        val ds = detect(cards)
        assertEquals(4, ds.size, "$ds")
        for (c in cards) {
            val d = near(ds, c.x, c.y, .02f)
            assertCardSized(d)
            assertTrue(d.longAxisDeg in 0f..180f, "$d")
            if (c.deg == 90f) assertTrue(d.longAxisDeg in 60f..120f, "rested $d")
            else assertTrue(tilt(d) < 10f, "upright $d")
        }
    }

    @Test fun farSideCardsDetected() {
        val ds = detect(listOf(SynthCard(.25f, .1f, 0f), SynthCard(.5f, .1f, 0f), SynthCard(.75f, .1f, 0f)))
        assertEquals(3, ds.size, "$ds")
        for (x in listOf(.25f, .5f, .75f)) assertCardSized(near(ds, x, .1f, .02f))
    }

    @Test fun tiltedCardAngleIsMeasuredFromVertical() {
        val ds = detect(listOf(SynthCard(.5f, .5f, 30f), SynthCard(.2f, .5f, 150f)))
        assertEquals(2, ds.size, "$ds")
        assertTrue(abs(near(ds, .5f, .5f, .02f).longAxisDeg - 30f) < 5f, "$ds")
        assertTrue(abs(near(ds, .2f, .5f, .02f).longAxisDeg - 150f) < 5f, "$ds")
    }

    @Test fun pilotOverlapStillOneDetection() {
        val ds = detect(listOf(SynthCard(.5f, .7f, 0f, overlap = true)))
        assertEquals(1, ds.size, "$ds")
        near(ds, .5f, .7f, .04f)
    }

    @Test fun pilotPeekingOutSlightlyStillOneDetection() {
        val ds = detect(listOf(SynthCard(.5f, .7f, 0f, overlap = true, overlapOffset = .015f)))
        assertEquals(1, ds.size, "$ds")
        near(ds, .5f, .7f, .04f)
    }

    @Test fun noCardsNoDetections() {
        assertEquals(emptyList(), detect(emptyList()))
    }

    @Test fun acceptsRgbaFrames() {
        val cards = listOf(SynthCard(.3f, .8f, 0f), SynthCard(.6f, .8f, 90f))
        val ds = detect(cards, rgba = true)
        assertEquals(2, ds.size, "$ds")
        cards.forEach { near(ds, it.x, it.y, .02f) }
    }

    @Test fun smallerCardsStillDetected() {
        val cards = listOf(SynthCard(.3f, .8f, 0f, long = .065f), SynthCard(.6f, .8f, 90f, long = .065f), SynthCard(.5f, .1f, 0f, long = .065f))
        val ds = detect(cards)
        assertEquals(3, ds.size, "$ds")
        for (c in cards) {
            val d = near(ds, c.x, c.y, .02f)
            assertTrue(abs(d.longSide - .065f) < .012f, "longSide $d")
        }
    }

    // Touching cards: rim = false, so no edge shows between the two faces and they form one blob.
    private val halfShortX = SyntheticTable.CARD_LONG * SyntheticTable.CARD_RATIO / 2 / testSetup.tableAspect
    private val halfShortY = SyntheticTable.CARD_LONG * SyntheticTable.CARD_RATIO / 2
    private val singles = listOf(SynthCard(.15f, .2f, 0f), SynthCard(.35f, .2f, 90f), SynthCard(.6f, .2f, 0f), SynthCard(.85f, .2f, 0f))

    private fun assertPair(ds: List<Detection>, a: Pt, b: Pt, rested: Boolean) {
        val da = near(ds, a.x, a.y, .02f)
        val db = near(ds, b.x, b.y, .02f)
        assertTrue(da !== db, "one detection matched both halves: $ds")
        for (d in listOf(da, db)) {
            assertCardSized(d)
            if (rested) assertTrue(d.longAxisDeg in 60f..120f, "rested $d") else assertTrue(tilt(d) < 10f, "upright $d")
        }
    }

    @Test fun splitsUprightCardsTouchingSideBySide() {
        val a = Pt(.5f - halfShortX, .7f)
        val b = Pt(.5f + halfShortX, .7f)
        val pair = listOf(a, b).map { SynthCard(it.x, it.y, 0f, rim = false) }
        val ds = detect(singles + pair) // the estimate comes from the singles in the same frame
        assertEquals(singles.size + 2, ds.size, "$ds")
        assertPair(ds, a, b, rested = false)
    }

    @Test fun splitsRestedCardsTouchingTopToBottom() {
        val a = Pt(.5f, .7f - halfShortY)
        val b = Pt(.5f, .7f + halfShortY)
        val detector = CardDetector(testSetup)
        val first = SyntheticTable.render(singles)
        assertEquals(singles.size, detector.detect(first).size)
        val frame = SyntheticTable.render(listOf(a, b).map { SynthCard(it.x, it.y, 90f, rim = false) })
        val ds = detector.detect(frame) // the estimate comes from the previous frame
        assertEquals(2, ds.size, "$ds")
        assertPair(ds, a, b, rested = true)
        first.release(); frame.release(); detector.release()
    }

    @Test fun touchingPairWithoutSizeEstimateIsAtMostOneDetection() {
        val ds = detect(listOf(SynthCard(.5f - halfShortX, .7f, 0f, rim = false), SynthCard(.5f + halfShortX, .7f, 0f, rim = false)))
        assertTrue(ds.size <= 1, "$ds")
    }

    @Test fun cardsFoundInsideTheMatEdgeWhenCornersAreTappedOutsideIt() {
        // Corners tapped ~25 px outside the mat: the mat's edge forms a closed ring around everything.
        val c = SyntheticTable.DEFAULT_CORNERS
        val outside = listOf(Pt(c[0].x - 25, c[0].y - 25), Pt(c[1].x + 25, c[1].y - 25), Pt(c[2].x + 25, c[2].y + 25), Pt(c[3].x - 25, c[3].y + 25))
        val frame = SyntheticTable.render(listOf(SynthCard(.3f, .8f, 0f), SynthCard(.6f, .5f, 90f), SynthCard(.5f, .15f, 0f)))
        val detector = CardDetector(testSetup.copy(corners = outside))
        val ds = detector.detect(frame)
        assertEquals(3, ds.size, "$ds")
        frame.release(); detector.release()
    }

    @Test fun cardInsidePrintedZoneIsFound() {
        // A printed zone outline of about 4 card areas with a non-card ratio (0.21 x 0.11 table heights).
        val zone = ZoneRect(.4f, .45f, .4f + .21f / 1.6f, .56f)
        val inside = SynthCard(zone.center.x, zone.center.y, 0f)
        val detector = CardDetector(testSetup)
        val warmUp = SyntheticTable.render(singles)
        assertEquals(singles.size, detector.detect(warmUp).size) // a size estimate exists from here on
        val frame = SyntheticTable.render(singles + inside, printed = listOf(zone))
        val ds = detector.detect(frame)
        assertEquals(singles.size + 1, ds.size, "$ds")
        assertCardSized(near(ds, inside.x, inside.y, .02f))
        warmUp.release(); frame.release(); detector.release()
    }

    /** Feeds [frame] up to [max] times; returns the 1-based call at which [ok] first held, or null. */
    private fun firstOk(detector: CardDetector, frame: Mat, max: Int, ok: (List<Detection>) -> Boolean): Int? =
        (1..max).firstOrNull { ok(detector.detect(frame)) }

    @Test fun sizeEstimateRecoversFromPairOnlyStart() {
        val pair = SyntheticTable.render(listOf(SynthCard(.5f - halfShortX, .7f, 0f, rim = false), SynthCard(.5f + halfShortX, .7f, 0f, rim = false)))
        val normal = SyntheticTable.render(singles)
        val detector = CardDetector(testSetup)
        repeat(3) { assertEquals(1, detector.detect(pair).size) } // the pair is taken for one card
        assertTrue(detector.detect(normal).isEmpty(), "singles read as half-size and are dropped at first")
        val k = DetectorConfig().resetAfterFrames
        val at = firstOk(detector, normal, k + 1) { ds -> ds.size == singles.size && ds.all { abs(it.longSide - SyntheticTable.CARD_LONG) < .015f } }
        assertTrue(at != null, "singles never recovered within ${k + 1} frames")
        pair.release(); normal.release(); detector.release()
    }

    @Test fun sizeEstimateRecoversFromSmallBlobStart() {
        // Small card-shaped blobs (long .064, half a card's area) seed the estimate; real cards then look like pairs.
        val small = SyntheticTable.render(singles.map { it.copy(long = .064f) })
        val normal = SyntheticTable.render(singles)
        val detector = CardDetector(testSetup)
        repeat(3) { assertEquals(singles.size, detector.detect(small).size) }
        assertEquals(2 * singles.size, detector.detect(normal).size, "real cards are split into phantom pairs at first")
        val k = DetectorConfig().resetAfterFrames
        val at = firstOk(detector, normal, k + 1) { ds -> ds.size == singles.size && ds.all { abs(it.longSide - SyntheticTable.CARD_LONG) < .015f } }
        assertTrue(at != null, "real cards still split after ${k + 1} frames")
        assertEquals(singles.size, detector.detect(normal).size, "stays recovered")
        small.release(); normal.release(); detector.release()
    }

    @Test fun repeatedCallsReuseStateWithoutDrift() {
        val frame = SyntheticTable.render(listOf(SynthCard(.3f, .8f, 0f)))
        val detector = CardDetector(testSetup)
        val first = detector.detect(frame)
        val empty = SyntheticTable.render(emptyList())
        assertEquals(emptyList(), detector.detect(empty))
        assertEquals(first, detector.detect(frame))
        frame.release(); empty.release(); detector.release()
    }

    /** Runs one detector over [frame] [frames] times (the typical size settles) and returns the last result. */
    private fun detectRepeatedly(frame: Mat, frames: Int = 4): List<Detection> {
        val detector = CardDetector(testSetup)
        var ds = emptyList<Detection>()
        repeat(frames) { ds = detector.detect(frame) }
        detector.release()
        return ds
    }

    private fun countFound(ds: List<Detection>, at: List<Pt>, tol: Float = .03f): Int =
        at.count { p -> ds.any { hypot(it.center.x - p.x, it.center.y - p.y) <= tol } }

    @Test fun darkFrontOnBlackTableIsDetected() {
        val face = RealCardTable.load("cards/barbatos-front-300.png")
        val frame = RealCardTable.render(face, RealCardTable.SIX, lum = 30.0, gain = 1.0, cardLong = .12)
        val ds = detectRepeatedly(frame)
        val found = countFound(ds, RealCardTable.SIX)
        assertTrue(found >= 5, "found $found of 6 dark fronts: $ds")
        assertTrue(ds.size <= 6, "extra detections: $ds")
        face.release(); frame.release()
    }

    @Test fun darkFrontsFoundAcrossExposures() {
        // Too strong a boost amplifies noise and loses far-side cards at high gain.
        val face = RealCardTable.load("cards/barbatos-front-300.png")
        for (lum in listOf(12.0, 30.0)) for (gain in listOf(1.0, 1.6)) for (long in listOf(.12, .09)) {
            val frame = RealCardTable.render(face, RealCardTable.SIX, lum, gain, long)
            val ds = detectRepeatedly(frame)
            val found = countFound(ds, RealCardTable.SIX)
            assertTrue(found >= 5 && ds.size <= 6, "lum $lum gain $gain long $long: found $found of 6 in $ds")
            frame.release()
        }
        face.release()
    }

    @Test fun cardBackOnBlackTableIsDetected() {
        val face = RealCardTable.load("cards/card-back-300.png")
        val frame = RealCardTable.render(face, RealCardTable.SIX, lum = 30.0, gain = 1.0, cardLong = .12)
        val ds = detectRepeatedly(frame)
        assertEquals(6, countFound(ds, RealCardTable.SIX), "$ds")
        assertEquals(6, ds.size, "$ds")
        face.release(); frame.release()
    }

    @Test fun emptyBlackTableNoDetections() {
        val frame = RealCardTable.render(null, emptyList(), lum = 30.0, gain = 1.6, cardLong = .12)
        assertEquals(emptyList(), detectRepeatedly(frame))
        frame.release()
    }
}
