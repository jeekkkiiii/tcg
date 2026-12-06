package com.gcgtracker.vision

import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Perspective correction between the camera image and the top-down table view.
 *
 * The setup's corners (image px, TL, TR, BR, BL) map to the warped rectangle's corners
 * (0,0), (W,0), (W,H), (0,H) with W = [warpWidth] and H = [warpHeight] = W / tableAspect, so one
 * warped pixel is the same physical length in x and y. Normalized table coordinates are
 * (px / W, py / H); y = 1 is the tablet's edge.
 *
 * Holds one small native Mat; call [release] when the setup is replaced.
 */
class Homography(setup: TableSetup, val warpWidth: Int = 1600) {
    val warpHeight = (warpWidth / setup.tableAspect).roundToInt()

    /** Image px → warped px. */
    private val forward: Mat
    private val fwd: DoubleArray
    private val inv: DoubleArray

    init {
        require(setup.corners.size == 4) { "need 4 corners, got ${setup.corners.size}" }
        val w = warpWidth.toDouble()
        val h = warpHeight.toDouble()
        val img = MatOfPoint2f(*setup.corners.map { Point(it.x.toDouble(), it.y.toDouble()) }.toTypedArray())
        val table = MatOfPoint2f(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h))
        forward = Imgproc.getPerspectiveTransform(img, table)
        val backward = Imgproc.getPerspectiveTransform(table, img)
        fwd = DoubleArray(9).also { forward.get(0, 0, it) }
        inv = DoubleArray(9).also { backward.get(0, 0, it) }
        img.release(); table.release(); backward.release()
    }

    /** Image px → normalized table coordinates. */
    fun imageToTable(p: Pt): Pt {
        val (x, y) = apply(fwd, p.x.toDouble(), p.y.toDouble())
        return Pt((x / warpWidth).toFloat(), (y / warpHeight).toFloat())
    }

    /** Normalized table coordinates → image px. */
    fun tableToImage(p: Pt): Pt {
        val (x, y) = apply(inv, p.x.toDouble() * warpWidth, p.y.toDouble() * warpHeight)
        return Pt(x.toFloat(), y.toFloat())
    }

    /** Warps a camera frame (any type) into the [warpWidth] × [warpHeight] top-down view. */
    fun warp(src: Mat, dst: Mat) {
        Imgproc.warpPerspective(src, dst, forward, Size(warpWidth.toDouble(), warpHeight.toDouble()), Imgproc.INTER_LINEAR)
    }

    fun release() = forward.release()

    private fun apply(m: DoubleArray, x: Double, y: Double): Pair<Double, Double> {
        val d = m[6] * x + m[7] * y + m[8]
        return Pair((m[0] * x + m[1] * y + m[2]) / d, (m[3] * x + m[4] * y + m[5]) / d)
    }
}

/**
 * First guess at the table's width / height from the tapped corners (TL, TR, BR, BL): the mean
 * top/bottom edge length over the mean left/right edge length, times 1.4 to undo the depth
 * foreshortening of a ~45° view. The user can adjust it on the setup screen.
 */
fun estimateTableAspect(corners: List<Pt>): Float {
    require(corners.size == 4) { "need 4 corners, got ${corners.size}" }
    fun len(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
    val (tl, tr, br, bl) = corners
    val horizontal = (len(tl, tr) + len(bl, br)) / 2
    val vertical = (len(tl, bl) + len(tr, br)) / 2
    return horizontal / vertical * 1.4f
}
