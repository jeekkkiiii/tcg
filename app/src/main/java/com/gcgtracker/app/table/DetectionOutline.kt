package com.gcgtracker.app.table

import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import kotlin.math.cos
import kotlin.math.sin

/**
 * The four corners of [d]'s rotated rectangle in normalized table coordinates. Sizes are in
 * table-height units, so x offsets are divided by [tableAspect] (width / height) to become
 * fractions of the width. [Detection.longAxisDeg] is measured from vertical, so the long axis
 * points along (sin a, -cos a) with y down.
 */
internal fun detectionCorners(d: Detection, tableAspect: Float): List<Pt> {
    val a = Math.toRadians(d.longAxisDeg.toDouble())
    val lx = sin(a).toFloat() * d.longSide / 2
    val ly = -cos(a).toFloat() * d.longSide / 2
    // Perpendicular to the long axis.
    val sx = -ly / d.longSide * d.shortSide
    val sy = lx / d.longSide * d.shortSide
    fun pt(dx: Float, dy: Float) = Pt(d.center.x + dx / tableAspect, d.center.y + dy)
    return listOf(pt(lx + sx, ly + sy), pt(lx - sx, ly - sy), pt(-lx - sx, -ly - sy), pt(-lx + sx, -ly + sy))
}
