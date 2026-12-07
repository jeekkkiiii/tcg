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
import org.opencv.imgproc.CLAHE
import org.opencv.imgproc.Imgproc
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Tuning for [CardDetector]. Area fractions are relative to the warped image's area
 * (warpWidth × warpHeight); ratios are short side / long side of the minimum-area rectangle
 * (a 63 × 88 mm card is 0.716); fill is contour area / rectangle area.
 *
 * [minAreaFrac] is 0.0012 rather than the plan's 0.003: at table aspect 1.6 a card with a long side
 * of 0.09 table heights covers only 0.0036 of the view, so 0.003 would lose every card once the
 * tapped play area is ~10 % deeper. 0.0012 keeps cards down to a long side of ~0.055 table heights
 * (a play area ~1.6 m deep); smaller blobs are not plausible cards. Blobs up to [maxAreaFrac] pass
 * the first filter; the typical-card-size check below then decides whether a blob is one card, two
 * touching cards, or neither.
 *
 * Typical card size: the median rectangle area of the last [typicalSamples] single-card
 * detections, used once there are at least [minTypicalSamples]. Relative to it, a blob is one card
 * at [singleMin]..[splitMin] ×, two touching cards at [splitMin]..[splitMax] ×, and dropped
 * otherwise.
 *
 * Recovery: a wrong estimate sustains itself (only blobs it calls single feed it). If the first
 * frames show only touching pairs, real cards later read as half-size and are dropped; if they
 * show small card-shaped blobs, real cards read as pairs and are split. So the history is
 * cleared after [resetAfterFrames] consecutive frames that have card-shaped blobs but none judged
 * single; the next frame bootstraps a new estimate. Frames with no card-shaped blob leave the
 * count unchanged.
 *
 * [holdsCardsMin]: a non-card hole (e.g. a zone outline printed on the playmat) is searched for
 * cards when its area exceeds this × the typical card area (or [maxAreaFrac] with no estimate).
 *
 * [contrastBoost]: apply CLAHE (contrast-limited adaptive histogram equalisation, clip limit
 * [claheClip], [claheTile] × [claheTile] tiles over the warped view) to the warped grey image
 * before the blur. Card fronts are full-art with near-black borders, so on a black table their
 * outline is only a few grey levels above the table and below the fixed Canny thresholds; CLAHE
 * stretches that local contrast. It also stretches sensor noise, so the clip limit is kept low:
 * with signed σ 6 noise, clip 3.0 on 8 × 8 tiles lost far-side cards at gain 1.6 and broke the
 * synthetic-table tests (cards read too wide). Measured on real card images on a simulated black
 * table (96 scenes: 4 fronts, table luminance 12 and 30, gain 1.0 and 1.6, long side 0.12 and
 * 0.09, 3 noise seeds): no boost 522/576 found (dark front at luminance 30, gain 1.0: 0–1 of 6);
 * clip 2.0 on 16 × 16 tiles 576/576, no detections on empty tables. Clip 1.5–2.0 with 12–20 tiles
 * all gave 576/576; clip 2.5 broke an existing test.
 */
data class DetectorConfig(
    val minAreaFrac: Float = 0.0012f,
    val maxAreaFrac: Float = 0.05f,
    val minRatio: Float = 0.58f,
    val maxRatio: Float = 0.86f,
    val minFill: Float = 0.80f,
    val canny1: Double = 50.0,
    val canny2: Double = 150.0,
    val singleMin: Double = 0.6,
    val splitMin: Double = 1.7,
    val splitMax: Double = 2.4,
    val typicalSamples: Int = 50,
    val minTypicalSamples: Int = 3,
    val resetAfterFrames: Int = 15,
    val holdsCardsMin: Double = 1.2,
    val contrastBoost: Boolean = true,
    val claheClip: Double = 2.0,
    val claheTile: Int = 16,
)

/**
 * Finds card-shaped rectangles in camera frames, in the top-down table view.
 *
 * Pipeline: grayscale → warp to the table view → CLAHE contrast boost (see
 * [DetectorConfig.contrastBoost]) → 5×5 Gaussian blur → Canny → one 3×3 dilation →
 * contour tree (RETR_TREE) → minimum-area rectangle, kept if its area, side ratio and fill pass
 * [DetectorConfig]. The tree is walked from the outside in and stops at the first card-shaped
 * contour on each branch, so edges inside a card (its art) never produce detections, while a
 * non-card outline (a frame-wide ring, an over-long unit + pilot union) is looked inside. For a
 * lone card this is the same as taking outer contours only (the plan's RETR_EXTERNAL).
 *
 * Touching cards: two cards placed edge to edge along their long sides (upright side by side, or
 * rested one above the other) form one blob of about twice a card's area whose ratio (0.70) is
 * card-like. The detector keeps a running typical single-card area (see [DetectorConfig]); a blob
 * of [DetectorConfig.splitMin]..[DetectorConfig.splitMax] × that area is split across its long
 * axis into two cards. The typical area comes from earlier frames; until those hold enough
 * samples, the current frame's blobs are pooled with them. **Limitation:** with no estimate yet
 * (e.g. the first frame shows only one touching pair), the pair is reported as one oversized
 * card. Three or more touching cards are dropped.
 *
 * A pilot tucked under a unit either sticks out a little, so the outline is the union and still
 * card-shaped (longer, center shifted toward the pilot), or far enough that the union fails the
 * ratio test. In the second case the unit is still found as a hole of the union, provided the
 * edge where the unit lies on the pilot shows; the pilot's visible strip is rejected by the ratio
 * or size test.
 *
 * Output units: [Detection.center] in normalized table coordinates; [Detection.longSide] and
 * [Detection.shortSide] in table-height units (px / warpHeight); [Detection.longAxisDeg] is the
 * long axis's angle from the warped view's vertical, folded into 0 until 180 (0 = upright,
 * 90 = sideways).
 *
 * Not thread-safe: working Mats and the typical-size history are reused across calls. Call
 * [release] when done (e.g. when the table setup changes).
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
    private val clahe: CLAHE? =
        if (cfg.contrastBoost) Imgproc.createCLAHE(cfg.claheClip, Size(cfg.claheTile.toDouble(), cfg.claheTile.toDouble())) else null

    /** Rectangle areas (warped px²) of recent single-card detections, oldest first. */
    private val singleAreas = ArrayDeque<Double>()

    /** Consecutive frames with card-shaped blobs but no single card (see [DetectorConfig.resetAfterFrames]). */
    private var framesWithoutSingle = 0

    /** A card-shaped blob in warped px; ([ux], [uy]) is the unit vector of its long axis. */
    private class Blob(val cx: Double, val cy: Double, val long: Double, val short: Double, val ux: Double, val uy: Double) {
        val area get() = long * short
    }

    /**
     * [frameRgba]: an RGBA (CV_8UC4) camera frame. Gray (CV_8UC1) and 3-channel (CV_8UC3) frames also
     * work; 3-channel frames are assumed to be in BGR order (OpenCV's default, used by the tests).
     */
    fun detect(frameRgba: Mat): List<Detection> {
        when (frameRgba.type()) {
            CvType.CV_8UC4 -> Imgproc.cvtColor(frameRgba, gray, Imgproc.COLOR_RGBA2GRAY)
            CvType.CV_8UC3 -> Imgproc.cvtColor(frameRgba, gray, Imgproc.COLOR_BGR2GRAY)
            CvType.CV_8UC1 -> frameRgba.copyTo(gray)
            else -> throw IllegalArgumentException("unsupported frame type ${CvType.typeToString(frameRgba.type())}")
        }
        // Converting before warping is equivalent and warps one channel instead of four.
        homography.warp(gray, table)
        clahe?.apply(table, table)
        Imgproc.GaussianBlur(table, table, blurSize, 0.0)
        Imgproc.Canny(table, edges, cfg.canny1, cfg.canny2)
        Imgproc.dilate(edges, edges, kernel)

        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_TREE, Imgproc.CHAIN_APPROX_SIMPLE)
        val blobs = try {
            outermostCards(contours, median(singleAreas.takeIf { it.size >= cfg.minTypicalSamples }))
        } finally {
            contours.forEach { it.release() }
        }
        return classify(blobs)
    }

    /**
     * Walks the contour tree from the top: a card-shaped contour is taken and its insides (the
     * art) are not visited. A non-card outline has its holes judged; a non-card hole is looked
     * inside only if it can hold a card: larger than [DetectorConfig.holdsCardsMin] × [typical]
     * (the typical card area from earlier frames), or than [DetectorConfig.maxAreaFrac] without
     * one. So an outline around everything (the mat's edge just inside the tapped corners), a
     * printed zone outline, or a unit + pilot union that is too long does not hide the cards
     * within it, and card art is never reached.
     *
     * A card-shaped hole smaller than [DetectorConfig.singleMin] × [typical] (without an estimate:
     * × the largest card-shaped hole beside it) is dropped. That is the visible strip of a pilot
     * next to the unit lying on it.
     */
    private fun outermostCards(contours: List<MatOfPoint>, typical: Double?): List<Blob> {
        if (contours.isEmpty()) return emptyList()
        val tree = IntArray(contours.size * 4) // per contour: next, previous, first child, parent
        hierarchy.get(0, 0, tree)
        fun children(i: Int) = generateSequence(tree[i * 4 + 2].takeIf { it >= 0 }) { tree[it * 4].takeIf { n -> n >= 0 } }

        val holdsCards = typical?.let { cfg.holdsCardsMin * it } ?: (cfg.maxAreaFrac * warpArea)
        val out = ArrayList<Blob>()
        val outlines = ArrayDeque<Int>() // outer contours (not holes) still to judge
        contours.indices.filterTo(outlines) { tree[it * 4 + 3] < 0 }
        while (outlines.isNotEmpty()) {
            val i = outlines.removeLast()
            val blob = toBlob(contours[i])
            if (blob != null) {
                out += blob
                continue
            }
            val holes = children(i).map { it to toBlob(contours[it]) }.toList()
            val reference = typical ?: holes.maxOfOrNull { it.second?.area ?: 0.0 } ?: 0.0
            for ((hole, holeBlob) in holes) {
                if (holeBlob == null) {
                    // A hole too small to hold a card is part of one (e.g. the visible strip of a
                    // pilot) and its insides are art.
                    if (Imgproc.contourArea(contours[hole]) > holdsCards) children(hole).forEach(outlines::addLast)
                } else if (holeBlob.area >= cfg.singleMin * reference) out += holeBlob
            }
        }
        return out
    }

    private fun classify(blobs: List<Blob>): List<Detection> {
        val typical = typicalArea(blobs)
        val out = ArrayList<Detection>()
        var singles = 0
        for (b in blobs) {
            val rel = if (typical == null) 1.0 else b.area / typical
            when {
                rel < cfg.singleMin || rel > cfg.splitMax -> Unit
                rel < cfg.splitMin -> {
                    out += detection(b.cx, b.cy, b.long, b.short, b.ux, b.uy)
                    remember(b.area)
                    singles++
                }
                else -> {
                    // Two cards side by side across the blob's long axis: each half is
                    // blob.short long, blob.long / 2 wide, and its long axis is perpendicular.
                    val off = b.long / 4
                    for (s in listOf(-1.0, 1.0)) {
                        out += detection(b.cx + s * off * b.ux, b.cy + s * off * b.uy, b.short, b.long / 2, -b.uy, b.ux)
                    }
                }
            }
        }
        when {
            blobs.isEmpty() -> Unit
            singles > 0 -> framesWithoutSingle = 0
            ++framesWithoutSingle >= cfg.resetAfterFrames -> {
                singleAreas.clear()
                framesWithoutSingle = 0
            }
        }
        return out
    }

    /** Median single-card area; the current frame's blobs fill in while history is short. */
    private fun typicalArea(blobs: List<Blob>): Double? {
        val samples = if (singleAreas.size >= cfg.minTypicalSamples) singleAreas.toList() else singleAreas + blobs.map { it.area }
        return median(samples.takeIf { it.size >= cfg.minTypicalSamples })
    }

    private fun median(samples: Collection<Double>?): Double? {
        if (samples.isNullOrEmpty()) return null
        val sorted = samples.sorted()
        val m = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[m] else (sorted[m - 1] + sorted[m]) / 2
    }

    private fun remember(area: Double) {
        singleAreas.addLast(area)
        while (singleAreas.size > cfg.typicalSamples) singleAreas.removeFirst()
    }

    private fun toBlob(contour: MatOfPoint): Blob? {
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
        val len = hypot(lx, ly)
        return Blob(rect.center.x, rect.center.y, long, short, lx / len, ly / len)
    }

    /** All arguments in warped px; ([ux], [uy]) is the long axis direction. */
    private fun detection(cx: Double, cy: Double, long: Double, short: Double, ux: Double, uy: Double): Detection {
        val deg = Math.toDegrees(atan2(ux, -uy))
        val folded = (((deg % 180.0) + 180.0) % 180.0).let { if (it >= 180.0) 0.0 else it }
        return Detection(
            center = Pt((cx / w).toFloat(), (cy / h).toFloat()),
            longSide = (long / h).toFloat(),
            shortSide = (short / h).toFloat(),
            longAxisDeg = folded.toFloat(),
        )
    }

    /** Frees the native working memory. The detector must not be used afterwards. */
    fun release() {
        listOf(gray, table, edges, hierarchy, points2f, kernel).forEach { it.release() }
        // The Java CLAHE has no release(); this frees its working buffers, the finalizer the rest.
        clahe?.collectGarbage()
        homography.release()
    }
}
