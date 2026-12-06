package com.gcgtracker.core.track

import kotlinx.serialization.Serializable
import kotlin.math.hypot

@Serializable
data class Pt(val x: Float, val y: Float) {
    fun dist(o: Pt): Float = hypot(x - o.x, y - o.y)
}

/** A rectangle in normalized table coordinates (0..1; y = 1 is the tablet's edge). */
@Serializable
data class ZoneRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val center: Pt get() = Pt((left + right) / 2, (top + bottom) / 2)

    fun contains(p: Pt): Boolean = p.x in left..right && p.y in top..bottom
}

/**
 * [corners] are 4 image-pixel points in the order top-left, top-right, bottom-right, bottom-left
 * as seen in the camera image. [tableAspect] is width / height of the corrected view.
 */
@Serializable
data class TableSetup(
    val corners: List<Pt>,
    val zoneA: ZoneRect,
    val zoneB: ZoneRect,
    val tableAspect: Float,
)

/**
 * One card-shaped rectangle found in a frame, in normalized table coordinates.
 * [longAxisDeg]: 0 = long side vertical (pointing toward the players), 90 = horizontal.
 */
data class Detection(val center: Pt, val longSide: Float, val shortSide: Float, val longAxisDeg: Float)
