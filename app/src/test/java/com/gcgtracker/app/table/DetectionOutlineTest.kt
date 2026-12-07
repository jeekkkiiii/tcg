package com.gcgtracker.app.table

import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import kotlin.test.Test
import kotlin.test.assertEquals

class DetectionOutlineTest {
    private fun assertCorners(expected: List<Pt>, actual: List<Pt>) {
        assertEquals(4, actual.size)
        for (e in expected) {
            val a = actual.minBy { (it.x - e.x) * (it.x - e.x) + (it.y - e.y) * (it.y - e.y) }
            assertEquals(e.x, a.x, 1e-4f)
            assertEquals(e.y, a.y, 1e-4f)
        }
    }

    @Test
    fun uprightCardAspect1() {
        val d = Detection(Pt(0.5f, 0.5f), longSide = 0.4f, shortSide = 0.2f, longAxisDeg = 0f)
        assertCorners(listOf(Pt(0.4f, 0.3f), Pt(0.6f, 0.3f), Pt(0.6f, 0.7f), Pt(0.4f, 0.7f)), detectionCorners(d, 1f))
    }

    @Test
    fun restedCardAspect2DividesXByAspect() {
        val d = Detection(Pt(0.5f, 0.5f), longSide = 0.4f, shortSide = 0.2f, longAxisDeg = 90f)
        // Long axis horizontal: half-long 0.2 height units = 0.1 of the width; half-short 0.1 high.
        assertCorners(listOf(Pt(0.4f, 0.4f), Pt(0.6f, 0.4f), Pt(0.6f, 0.6f), Pt(0.4f, 0.6f)), detectionCorners(d, 2f))
    }

    @Test
    fun uprightCardAspect2() {
        val d = Detection(Pt(0.5f, 0.5f), longSide = 0.4f, shortSide = 0.2f, longAxisDeg = 0f)
        assertCorners(listOf(Pt(0.45f, 0.3f), Pt(0.55f, 0.3f), Pt(0.55f, 0.7f), Pt(0.45f, 0.7f)), detectionCorners(d, 2f))
    }
}
