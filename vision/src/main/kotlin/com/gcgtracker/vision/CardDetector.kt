package com.gcgtracker.vision

import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Tuning for [CardDetector]. Area fractions are relative to the warped image's area
 * (warpWidth × warpHeight); ratios are short side / long side of the minimum-area rectangle
 * (a 63 × 88 mm card is 0.716); fill is contour area / rectangle area.
 */
data class DetectorConfig(
    val minAreaFrac: Float = 0.003f,
    val maxAreaFrac: Float = 0.05f,
    val minRatio: Float = 0.58f,
    val maxRatio: Float = 0.86f,
    val minFill: Float = 0.80f,
    val canny1: Double = 50.0,
    val canny2: Double = 150.0,
)

/**
 * Finds card-shaped rectangles in camera frames, in the top-down table view.
 *
 * Pipeline: grayscale → warp to the table view → 5×5 Gaussian blur → Canny → one 3×3 dilation →
 * outer contours (RETR_EXTERNAL) → minimum-area rectangle, kept if its area, side ratio and fill
 * pass [DetectorConfig]. Edges inside a card (its art) never produce contours of their own, because
 * only the outermost outlines are taken.
 *
 * A pilot tucked under a unit either sticks out a little, so the outline is the union and still
 * card-shaped (longer, center shifted toward the pilot), or far enough that the union fails the
 * ratio test. In the second case the unit is still found when the edge between the unit and the
 * pilot separates their edge rings; the pilot's visible strip is rejected by the ratio or area test.
 *
 * Output units: [Detection.center] in normalized table coordinates; [Detection.longSide] and
 * [Detection.shortSide] in table-height units (px / warpHeight); [Detection.longAxisDeg] is the
 * long axis's angle from the warped view's vertical, folded into 0 until 180 (0 = upright,
 * 90 = sideways).
 *
 * Not thread-safe: working Mats are reused across calls. Call [release] when done.
 */
class CardDetector(setup: TableSetup, private val cfg: DetectorConfig = DetectorConfig()) {
    private val homography = Homography(setup)
    private val w = homography.warpWidth.toDouble()
    private val h = homography.warpHeight.toDouble()
    private val warpArea = w * h

    private val gray = Mat()
    private val table = Mat()
    private val edges = Mat()
    private val hierarchy = Mat()
    private val points2f = MatOfPoint2f()
    private val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
    private val blurSize = Size(5.0, 5.0)
    private val corners = arrayOfNulls<Point>(4)

    /** [frameRgba]: an RGBA (CV_8UC4) camera frame; BGR (CV_8UC3) and gray (CV_8UC1) also work. */
    fun detect(frameRgba: Mat): List<Detection> {
        when (frameRgba.type()) {
            CvType.CV_8UC4 -> Imgproc.cvtColor(frameRgba, gray, Imgproc.COLOR_RGBA2GRAY)
            CvType.CV_8UC3 -> Imgproc.cvtColor(frameRgba, gray, Imgproc.COLOR_BGR2GRAY)
            CvType.CV_8UC1 -> frameRgba.copyTo(gray)
            else -> throw IllegalArgumentException("unsupported frame type ${CvType.typeToString(frameRgba.type())}")
        }
        // Converting before warping is equivalent and warps one channel instead of four.
        homography.warp(gray, table)
        Imgproc.GaussianBlur(table, table, blurSize, 0.0)
        Imgproc.Canny(table, edges, cfg.canny1, cfg.canny2)
        Imgproc.dilate(edges, edges, kernel)

        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        try {
            return contours.mapNotNull(::toDetection)
        } finally {
            contours.forEach { it.release() }
        }
    }

    private fun toDetection(contour: MatOfPoint): Detection? {
        if (contour.rows() < 4) return null
        val box = Imgproc.boundingRect(contour)
        if (box.area() < cfg.minAreaFrac * warpArea) return null // the min-area rect is never larger

        contour.convertTo(points2f, CvType.CV_32F)
        val rect = Imgproc.minAreaRect(points2f)
        val long = max(rect.size.width, rect.size.height)
        val short = min(rect.size.width, rect.size.height)
        if (long <= 0.0) return null
        val rectArea = long * short
        val areaFrac = rectArea / warpArea
        if (areaFrac < cfg.minAreaFrac || areaFrac > cfg.maxAreaFrac) return null
        val ratio = short / long
        if (ratio < cfg.minRatio || ratio > cfg.maxRatio) return null
        if (Imgproc.contourArea(contour) / rectArea < cfg.minFill) return null

        rect.points(corners)
        val (p0, p1, p2) = corners.map { it!! }
        val e1x = p1.x - p0.x; val e1y = p1.y - p0.y
        val e2x = p2.x - p1.x; val e2y = p2.y - p1.y
        val (lx, ly) = if (hypot(e1x, e1y) >= hypot(e2x, e2y)) e1x to e1y else e2x to e2y
        val deg = Math.toDegrees(atan2(lx, -ly))
        val folded = (((deg % 180.0) + 180.0) % 180.0).let { if (it >= 180.0) 0.0 else it }

        return Detection(
            center = Pt((rect.center.x / w).toFloat(), (rect.center.y / h).toFloat()),
            longSide = (long / h).toFloat(),
            shortSide = (short / h).toFloat(),
            longAxisDeg = folded.toFloat(),
        )
    }

    /** Frees the native working memory. The detector must not be used afterwards. */
    fun release() {
        listOf(gray, table, edges, hierarchy, points2f, kernel).forEach { it.release() }
        homography.release()
    }
}
