package com.gcgtracker.app.setup

import com.gcgtracker.core.game.Command
import com.gcgtracker.core.game.Side
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableView
import com.gcgtracker.core.track.ZoneRect
import kotlin.math.hypot

/** Pure geometry and form logic behind [SetupScreen]. */
object SetupLogic {
    /** Corner handles start inset this fraction of the analysis image from each edge. */
    const val CORNER_INSET = 0.15f
    const val MIN_ASPECT = 0.8f
    const val MAX_ASPECT = 2.5f
    private const val FALLBACK_ASPECT = 1.4f

    /** Smallest zone width / height, in normalized table units. */
    const val MIN_ZONE = 0.1f

    /** Player A sits at the tablet's edge (y = 1): the lower half, inset 3%. */
    val DEFAULT_ZONE_A = ZoneRect(0.03f, 0.53f, 0.97f, 0.97f)

    /** Player B sits across the table: the upper half, inset 3%. */
    val DEFAULT_ZONE_B = ZoneRect(0.03f, 0.03f, 0.97f, 0.47f)

    /** Left half and right half, each inset 3%, for the end-of-table view. */
    private val END_LEFT = ZoneRect(0.03f, 0.03f, 0.47f, 0.97f)
    private val END_RIGHT = ZoneRect(0.53f, 0.03f, 0.97f, 0.97f)

    /**
     * The default (zone A, zone B) for [view]. [aOnLeft] only matters in the end-of-table view,
     * where the left player gets the left half.
     */
    fun defaultZones(view: TableView, aOnLeft: Boolean): Pair<ZoneRect, ZoneRect> = when (view) {
        TableView.PLAYER_SIDE -> DEFAULT_ZONE_A to DEFAULT_ZONE_B
        TableView.TABLE_END -> if (aOnLeft) END_LEFT to END_RIGHT else END_RIGHT to END_LEFT
    }

    /** TL, TR, BR, BL inset [CORNER_INSET] of the analysis image. */
    fun defaultCorners(width: Int, height: Int): List<Pt> {
        val l = width * CORNER_INSET
        val t = height * CORNER_INSET
        val r = width - l
        val b = height - t
        return listOf(Pt(l, t), Pt(r, t), Pt(r, b), Pt(l, b))
    }

    fun clampToImage(p: Pt, width: Int, height: Int) =
        Pt(p.x.coerceIn(0f, width.toFloat()), p.y.coerceIn(0f, height.toFloat()))

    /** Index of the point nearest [touch] within [radius], or null. */
    fun nearestHandle(points: List<Pt>, touch: Pt, radius: Float): Int? =
        points.indices
            .map { it to hypot(points[it].x - touch.x, points[it].y - touch.y) }
            .filter { it.second <= radius }
            .minByOrNull { it.second }?.first

    fun clampAspect(a: Float): Float = if (a.isNaN()) FALLBACK_ASPECT else a.coerceIn(MIN_ASPECT, MAX_ASPECT)

    enum class ZoneHandle { TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT, BODY }

    /**
     * What a touch at [p] (normalized table coordinates) grabs on [r], drawn in a
     * [widthPx] × [heightPx] box: the nearest corner handle within [radiusPx], else the body.
     */
    fun hitZone(r: ZoneRect, p: Pt, widthPx: Float, heightPx: Float, radiusPx: Float): ZoneHandle? {
        val corners = listOf(
            ZoneHandle.TOP_LEFT to Pt(r.left, r.top),
            ZoneHandle.TOP_RIGHT to Pt(r.right, r.top),
            ZoneHandle.BOTTOM_RIGHT to Pt(r.right, r.bottom),
            ZoneHandle.BOTTOM_LEFT to Pt(r.left, r.bottom),
        )
        val nearest = corners
            .map { (h, c) -> h to hypot((c.x - p.x) * widthPx, (c.y - p.y) * heightPx) }
            .filter { it.second <= radiusPx }
            .minByOrNull { it.second }
        return nearest?.first ?: ZoneHandle.BODY.takeIf { r.contains(p) }
    }

    /**
     * Applies a drag of ([dx], [dy]) normalized units to [handle] of [r]. The body moves without
     * changing size; a corner resizes. The result stays within 0..1 and at least [MIN_ZONE] wide
     * and high.
     */
    fun dragZone(r: ZoneRect, handle: ZoneHandle, dx: Float, dy: Float): ZoneRect = when (handle) {
        ZoneHandle.BODY -> {
            val mx = dx.coerceIn(-r.left, 1f - r.right)
            val my = dy.coerceIn(-r.top, 1f - r.bottom)
            ZoneRect(r.left + mx, r.top + my, r.right + mx, r.bottom + my)
        }
        else -> {
            val movesLeft = handle == ZoneHandle.TOP_LEFT || handle == ZoneHandle.BOTTOM_LEFT
            val movesTop = handle == ZoneHandle.TOP_LEFT || handle == ZoneHandle.TOP_RIGHT
            val left = if (movesLeft) (r.left + dx).coerceIn(0f, r.right - MIN_ZONE) else r.left
            val right = if (!movesLeft) (r.right + dx).coerceIn(r.left + MIN_ZONE, 1f) else r.right
            val top = if (movesTop) (r.top + dy).coerceIn(0f, r.bottom - MIN_ZONE) else r.top
            val bottom = if (!movesTop) (r.bottom + dy).coerceIn(r.top + MIN_ZONE, 1f) else r.bottom
            ZoneRect(left, top, right, bottom)
        }
    }

    /**
     * Whether frames of size [current] can use corners tapped in [tapped]. A different size (the
     * view rotated, another resolution) makes the corners meaningless. Unknown sizes (no frame
     * yet, or a setup saved without its size) are not treated as a mismatch.
     */
    fun cameraMatches(tapped: ImageSize?, current: ImageSize?): Boolean =
        tapped == null || current == null || tapped == current

    /** RenameSide commands for names that changed; blank names keep the current one. */
    fun renameCommands(current: Map<Side, String>, nameA: String, nameB: String): List<Command> =
        listOf(Side.A to nameA, Side.B to nameB).mapNotNull { (side, raw) ->
            val name = raw.trim()
            if (name.isEmpty() || name == current[side]) null else Command.RenameSide(side, name)
        }
}
