package com.gcgtracker.app.camera

import com.gcgtracker.core.track.Pt
import kotlin.math.abs

/**
 * A 3×3 point transform in `android.graphics.Matrix.getValues` order (scaleX, skewX, transX,
 * skewY, scaleY, transY, persp0, persp1, persp2). Pure Kotlin so the view ↔ image mapping can be
 * unit-tested and used without allocating Android matrices per touch.
 */
class PointTransform(values: FloatArray) {
    private val m = DoubleArray(9) { values[it].toDouble() }

    init {
        require(values.size == 9) { "need 9 values, got ${values.size}" }
    }

    fun map(p: Pt): Pt {
        val x = p.x.toDouble()
        val y = p.y.toDouble()
        val w = m[6] * x + m[7] * y + m[8]
        return Pt(((m[0] * x + m[1] * y + m[2]) / w).toFloat(), ((m[3] * x + m[4] * y + m[5]) / w).toFloat())
    }

    /** The inverse transform, or null when this one is singular. */
    fun inverse(): PointTransform? {
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        val scale = m.maxOf { abs(it) }
        if (scale == 0.0 || abs(det) <= 1e-12 * scale * scale * scale) return null
        val adj = doubleArrayOf(
            e * i - f * h, c * h - b * i, b * f - c * e,
            f * g - d * i, a * i - c * g, c * d - a * f,
            d * h - e * g, b * g - a * h, a * e - b * d,
        )
        return PointTransform(FloatArray(9) { (adj[it] / det).toFloat() })
    }

    companion object {
        val IDENTITY = PointTransform(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))
    }
}
