package com.gcgtracker.core.track

import kotlinx.serialization.Serializable
import kotlin.math.hypot

@Serializable
data class Pt(val x: Float, val y: Float)

/**
 * Physical distance between two normalized table points, in table-height units: x is normalized
 * to the table's width, so dx is scaled by [aspect] (width / height); dy is used as is.
 */
fun tableDist(a: Pt, b: Pt, aspect: Float): Float = hypot((a.x - b.x) * aspect, a.y - b.y)

/** A rectangle in normalized table coordinates (0..1; y = 1 is the tablet's edge). */
@Serializable
data class ZoneRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val center: Pt get() = Pt((left + right) / 2, (top + bottom) / 2)

    fun contains(p: Pt): Boolean = p.x in left..right && p.y in top..bottom
}

/** Where the tablet stands relative to the players. */
@Serializable
enum class TableView {
    /** Behind one player, looking across the table: players are near (y → 1) and far (y → 0). */
    PLAYER_SIDE,

    /** At the end of the table, between the players: players are left (x → 0) and right (x → 1). */
    TABLE_END,
}

/**
 * [corners] are 4 image-pixel points in the order top-left, top-right, bottom-right, bottom-left
 * as seen in the camera image. [tableAspect] is width / height of the corrected view. [view] says
 * where the tablet stands; it decides which card axis counts as upright (see [Tracker]). Setups
 * saved before it existed load as [TableView.PLAYER_SIDE].
 */
@Serializable
data class TableSetup(
    val corners: List<Pt>,
    val zoneA: ZoneRect,
    val zoneB: ZoneRect,
    val tableAspect: Float,
    val view: TableView = TableView.PLAYER_SIDE,
) {
    /** See [tableDist]. */
    fun dist(a: Pt, b: Pt): Float = tableDist(a, b, tableAspect)
}

/**
 * One card-shaped rectangle found in a frame.
 *
 * [center] is in normalized table coordinates (x 0..1 across the width, y 0..1 down the height,
 * y = 1 at the tablet's edge). [longSide] and [shortSide] are lengths in **table-height units**
 * (1.0 = the table's height), the same units [tableDist] measures distances in.
 * [longAxisDeg]: 0 = long side vertical (in the corrected view), 90 = horizontal. Which of the two
 * is upright depends on [TableView].
 */
data class Detection(val center: Pt, val longSide: Float, val shortSide: Float, val longAxisDeg: Float)
