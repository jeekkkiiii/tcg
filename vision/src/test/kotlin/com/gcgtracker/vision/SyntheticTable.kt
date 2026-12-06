package com.gcgtracker.vision

import com.gcgtracker.core.track.Pt
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A card to draw on the synthetic table. [x], [y] are normalized table coordinates of its center
 * (y = 1 at the tablet's edge); [deg] is the long axis's angle from the vertical (0 = upright,
 * 90 = rested). With [overlap], a second card (a tucked pilot) lies underneath, shifted
 * [overlapOffset] table heights upward.
 */
data class SynthCard(
    val x: Float,
    val y: Float,
    val deg: Float,
    val overlap: Boolean = false,
    val overlapOffset: Float = SyntheticTable.PILOT_OFFSET,
)

/**
 * Renders deterministic BGR (CV_8UC3) camera frames of a card table.
 *
 * The table is drawn top-down at [TABLE_H] px high and `TABLE_H × tableAspect` px wide, then
 * perspective-warped so its corners land on the given image corners (TL, TR, BR, BL), and
 * Gaussian sensor noise (fixed seed) is added to the whole frame.
 *
 * Card size: long side = [CARD_LONG] × table height (0.09, i.e. 8.8 cm cards on a table area
 * about 1 m deep; a card is ~3.6 % of the long side by ~5.6 % of the width at aspect 1.6), short
 * side = long × 63 / 88. A card is a near-white face with a 2 px grey rim (the card's cut edge and
 * its contact shadow, which is what separates a unit from the pilot tucked under it) and a darker
 * art box in its upper half. Only the rim → face edge is a strong Canny edge (the rim is close to
 * the table's grey level). With a 1 px rim the unit's and the pilot's edge rings touch and, at the
 * default [PILOT_OFFSET], the detector sees only their non-card-shaped union.
 */
object SyntheticTable {
    const val TABLE_H = 1000
    const val CARD_LONG = 0.09f
    const val CARD_RATIO = 63f / 88f
    const val PILOT_OFFSET = 0.06f

    val DEFAULT_CORNERS = listOf(Pt(560f, 300f), Pt(1360f, 300f), Pt(1800f, 1300f), Pt(120f, 1300f))

    private val FLOOR = Scalar(70.0, 80.0, 95.0)
    private val TABLE = Scalar(40.0, 85.0, 30.0)
    private val FACE = Scalar(232.0, 236.0, 236.0)
    private val RIM = Scalar(105.0, 105.0, 105.0)
    private val ART = Scalar(110.0, 70.0, 55.0)

    fun render(
        cards: List<SynthCard>,
        corners: List<Pt> = DEFAULT_CORNERS,
        imgW: Int = 1920,
        imgH: Int = 1440,
        noise: Double = 8.0,
        tableAspect: Float = 1.6f,
        seed: Long = 7L,
    ): Mat {
        val tw = (TABLE_H * tableAspect).roundToInt()
        val th = TABLE_H
        val table = Mat(th, tw, CvType.CV_8UC3, TABLE)
        for (c in cards) {
            if (c.overlap) drawCard(table, c.x * tw, (c.y - c.overlapOffset) * th, c.deg)
            drawCard(table, c.x * tw, c.y * th, c.deg)
        }

        val src = MatOfPoint2f(Point(0.0, 0.0), Point(tw.toDouble(), 0.0), Point(tw.toDouble(), th.toDouble()), Point(0.0, th.toDouble()))
        val dst = MatOfPoint2f(*corners.map { Point(it.x.toDouble(), it.y.toDouble()) }.toTypedArray())
        val h = Imgproc.getPerspectiveTransform(src, dst)
        val frame = Mat(imgH, imgW, CvType.CV_8UC3, FLOOR)
        Imgproc.warpPerspective(table, frame, h, Size(imgW.toDouble(), imgH.toDouble()), Imgproc.INTER_LINEAR, Core.BORDER_TRANSPARENT)

        if (noise > 0) {
            Core.setRNGSeed(seed.toInt())
            val n = Mat(imgH, imgW, CvType.CV_16SC3)
            Core.randn(n, 0.0, noise)
            val f16 = Mat()
            frame.convertTo(f16, CvType.CV_16SC3)
            Core.add(f16, n, f16)
            f16.convertTo(frame, CvType.CV_8UC3) // saturating
            n.release(); f16.release()
        }
        table.release(); src.release(); dst.release(); h.release()
        return frame
    }

    /** Draws one card centered at ([cx], [cy]) top-down px, long axis [deg] from the vertical. */
    private fun drawCard(img: Mat, cx: Float, cy: Float, deg: Float) {
        val long = CARD_LONG * TABLE_H
        val short = long * CARD_RATIO
        val t = Math.toRadians(deg.toDouble())
        // Unit vectors: along the short side (u) and toward the card's top (w).
        val ux = cos(t); val uy = sin(t)
        val wx = sin(t); val wy = -cos(t)
        fun at(u: Double, w: Double) = Point(cx + u * ux + w * wx, cy + u * uy + w * wy)
        fun quad(u0: Double, u1: Double, w0: Double, w1: Double) =
            MatOfPoint(at(u0, w0), at(u1, w0), at(u1, w1), at(u0, w1))

        val hs = short / 2.0
        val hl = long / 2.0
        val outline = quad(-hs, hs, -hl, hl)
        Imgproc.fillConvexPoly(img, outline, FACE, Imgproc.LINE_AA)
        val art = quad(-hs * 0.86, hs * 0.86, hl * 0.05, hl * 0.84)
        Imgproc.fillConvexPoly(img, art, ART, Imgproc.LINE_AA)
        Imgproc.polylines(img, listOf(outline), true, RIM, 2, Imgproc.LINE_AA)
        outline.release(); art.release()
    }
}
