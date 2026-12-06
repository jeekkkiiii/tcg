package com.gcgtracker.app.table

import com.gcgtracker.core.game.CardView
import com.gcgtracker.core.game.TrackStatus
import com.gcgtracker.core.track.Pt

/**
 * Maps normalized table coordinates to overlay (PreviewView) pixels: table → analysis image via
 * the setup's homography, then image → view via the camera pipeline's transform. Pure, so the
 * overlay's placement and tap targeting can be unit-tested.
 */
class OverlayMapper(
    private val tableToImage: (Pt) -> Pt,
    private val imageToView: (Pt) -> Pt,
) {
    fun toView(p: Pt): Pt = imageToView(tableToImage(p))

    /**
     * The trackId of the VISIBLE card whose center (in view px) is nearest to [viewPt] and at
     * most [radiusPx] away, or null. Cards not on the video (hidden, lost, restoring) are skipped.
     */
    fun hitTest(viewPt: Pt, cards: List<CardView>, radiusPx: Float = 60f): Int? {
        val r2 = radiusPx * radiusPx
        var best: Int? = null
        var bestD2 = Float.MAX_VALUE
        for (cv in cards) {
            val c = cv.card
            if (c.status != TrackStatus.VISIBLE) continue
            val v = toView(Pt(c.x, c.y))
            val dx = v.x - viewPt.x
            val dy = v.y - viewPt.y
            val d2 = dx * dx + dy * dy
            if (d2 <= r2 && d2 < bestD2) {
                best = c.trackId
                bestD2 = d2
            }
        }
        return best
    }
}
