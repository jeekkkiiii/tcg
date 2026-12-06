package com.gcgtracker.app.camera

import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.core.track.ZoneRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DetectionLoopTest {
    private fun setup(x: Float) = TableSetup(
        corners = listOf(Pt(x, 0f), Pt(100f, 0f), Pt(100f, 100f), Pt(0f, 100f)),
        zoneA = ZoneRect(0f, 0.5f, 1f, 1f),
        zoneB = ZoneRect(0f, 0f, 1f, 0.5f),
        tableAspect = 1.5f,
    )

    private class FakeDetector(val setup: TableSetup, val log: MutableList<String>, val fail: Boolean = false) :
        DetectionLoop.Detector<String> {
        var released = false
        override fun detect(frame: String): List<Detection> {
            check(!released) { "used after release" }
            if (fail) throw IllegalStateException("boom")
            log += "detect $frame with ${setup.corners[0].x}"
            return listOf(Detection(Pt(0.5f, 0.5f), 0.2f, 0.14f, 0f))
        }
        override fun release() { released = true; log += "release ${setup.corners[0].x}" }
    }

    private class Harness(var current: TableSetup?, val failCreateFor: Float? = null, val failDetect: Boolean = false) {
        var accepts = true
        var transientCreateFailures = 0
        var createCalls = 0
        val log = mutableListOf<String>()
        val fed = mutableListOf<Pair<Int, Long>>()
        val warnings = mutableListOf<String>()
        val created = mutableListOf<FakeDetector>()
        val loop = DetectionLoop(
            setup = { current },
            frameAccepted = { accepts },
            create = { s ->
                createCalls++
                if (s.corners[0].x == failCreateFor) throw IllegalArgumentException("degenerate")
                if (transientCreateFailures > 0) {
                    transientCreateFailures--
                    throw IllegalStateException("native allocation failed")
                }
                FakeDetector(s, log, failDetect).also { created += it }
            },
            onDetections = { dets, now -> fed += dets.size to now },
            warn = { msg, _ -> warnings += msg },
        )
    }

    @Test
    fun withoutSetupStillFeedsEmptyFrames() {
        val h = Harness(current = null)
        h.loop.onFrame("f1", 10)
        h.loop.onFrame("f2", 20)
        assertEquals(listOf(0 to 10L, 0 to 20L), h.fed)
        assertTrue(h.created.isEmpty())
    }

    @Test
    fun detectsAndFeedsEveryFrame() {
        val h = Harness(current = setup(0f))
        h.loop.onFrame("f1", 10)
        h.loop.onFrame("f2", 20)
        assertEquals(listOf(1 to 10L, 1 to 20L), h.fed)
        assertEquals(1, h.created.size, "detector is reused while the setup is unchanged")
    }

    @Test
    fun setupChangeReleasesOldDetectorBeforeUsingNew() {
        val h = Harness(current = setup(0f))
        h.loop.onFrame("f1", 10)
        h.current = setup(5f)
        h.loop.onFrame("f2", 20)
        assertEquals(listOf("detect f1 with 0.0", "release 0.0", "detect f2 with 5.0"), h.log)
        assertTrue(h.created[0].released)
        h.loop.release()
        assertTrue(h.created[1].released)
        assertEquals("release 5.0", h.log.last())
    }

    @Test
    fun setupClearedReleasesDetector() {
        val h = Harness(current = setup(0f))
        h.loop.onFrame("f1", 10)
        h.current = null
        h.loop.onFrame("f2", 20)
        assertTrue(h.created[0].released)
        assertEquals(listOf(1 to 10L, 0 to 20L), h.fed)
    }

    @Test
    fun degenerateSetupIsNotRetriedEveryFrame() {
        val h = Harness(current = setup(7f), failCreateFor = 7f)
        h.loop.onFrame("f1", 10)
        h.loop.onFrame("f2", 20)
        assertEquals(listOf(0 to 10L, 0 to 20L), h.fed)
        assertEquals(1, h.warnings.size)
        h.current = setup(0f)
        h.loop.onFrame("f3", 30)
        assertEquals(1 to 30L, h.fed.last())
    }

    @Test
    fun detectFailureIsCaughtAndRateLimited() {
        val h = Harness(current = setup(0f), failDetect = true)
        h.loop.onFrame("f1", 10)
        h.loop.onFrame("f2", 20)
        // Frames whose detection failed are skipped rather than fed as "nothing on the table".
        assertTrue(h.fed.isEmpty())
        assertEquals(1, h.warnings.size, "repeated failures within the window are logged once")
        h.loop.onFrame("f3", 10 + DetectionLoop.WARN_INTERVAL_MS + 1)
        assertEquals(2, h.warnings.size)
    }

    @Test
    fun afterReleaseFramesAreIgnored() {
        val h = Harness(current = setup(0f))
        h.loop.onFrame("f1", 10)
        h.loop.release()
        h.loop.onFrame("f2", 20)
        assertEquals(listOf(1 to 10L), h.fed)
        assertEquals(1, h.created.size)
    }

    @Test
    fun rejectedFramesAreNeitherDetectedNorFedAndDropTheDetector() {
        val h = Harness(current = setup(0f))
        h.loop.onFrame("f1", 10)
        h.accepts = false
        h.loop.onFrame("f2", 20)
        h.loop.onFrame("f3", 30)
        assertEquals(listOf(1 to 10L), h.fed, "a stale setup must not age cards out either")
        assertTrue(h.created[0].released)
        h.accepts = true
        h.loop.onFrame("f4", 40)
        assertEquals(1 to 40L, h.fed.last())
        assertEquals(2, h.created.size)
    }

    @Test
    fun unexpectedCreateFailureIsRetriedOnALaterFrame() {
        val h = Harness(current = setup(0f))
        h.transientCreateFailures = 1
        h.loop.onFrame("f1", 10)
        assertTrue(h.fed.isEmpty(), "the failed frame is skipped, not reported as an empty table")
        assertEquals(1, h.warnings.size)
        h.loop.onFrame("f2", 20)
        assertEquals(listOf(1 to 20L), h.fed)
        assertEquals(2, h.createCalls)
        h.loop.onFrame("f3", 30)
        assertEquals(2, h.createCalls, "a working detector is reused")
    }
}
