package com.gcgtracker.app.camera

import com.gcgtracker.core.track.Pt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PointTransformTest {
    private fun assertNear(e: Pt, a: Pt) {
        assertEquals(e.x, a.x, 1e-3f, "x of $a")
        assertEquals(e.y, a.y, 1e-3f, "y of $a")
    }

    // Android Matrix.getValues order: scaleX, skewX, transX, skewY, scaleY, transY, persp0, persp1, persp2.
    private val scaleShift = PointTransform(floatArrayOf(2f, 0f, 10f, 0f, 3f, -5f, 0f, 0f, 1f))

    @Test
    fun mapsWithScaleAndTranslation() {
        assertNear(Pt(12f, -2f), scaleShift.map(Pt(1f, 1f)))
    }

    @Test
    fun inverseRoundTrips() {
        val inv = scaleShift.inverse()!!
        assertNear(Pt(1f, 1f), inv.map(Pt(12f, -2f)))
        // A 90° rotation (as when the preview is rotated relative to the buffer) plus a shift.
        val rot = PointTransform(floatArrayOf(0f, -1f, 100f, 1f, 0f, 20f, 0f, 0f, 1f))
        val p = Pt(7f, 3f)
        assertNear(Pt(97f, 27f), rot.map(p))
        assertNear(p, rot.inverse()!!.map(rot.map(p)))
    }

    @Test
    fun handlesPerspectiveRow() {
        val m = PointTransform(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0.001f, 0f, 1f))
        val p = Pt(100f, 50f)
        assertNear(Pt(100f / 1.1f, 50f / 1.1f), m.map(p))
        assertNear(p, m.inverse()!!.map(m.map(p)))
    }

    @Test
    fun singularHasNoInverse() {
        assertNull(PointTransform(floatArrayOf(1f, 2f, 0f, 2f, 4f, 0f, 0f, 0f, 1f)).inverse())
    }
}
