package com.gcgtracker.vision

import com.gcgtracker.core.track.Pt
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

/**
 * Renders BGR (CV_8UC3) camera frames of real card images lying upright on a flat grey table, for
 * dark-card tests.
 *
 * The table is drawn top-down at [TABLE_W] × [TABLE_H] px in a flat grey of luminance `lum`; each
 * card image is resized so its long side is `cardLong` × the table height (63:88) and pasted with
 * its center at the given normalized table point. The view is warped so the table's corners land
 * on [testSetup]'s corners in a 1920 × 1440 frame whose surroundings are the same grey (the whole
 * surface is the dark table). Gaussian noise (σ [NOISE], fixed seed) is added, then the frame is
 * multiplied by `gain` (camera exposure), saturating.
 */
object RealCardTable {
    const val TABLE_W = 1600
    const val TABLE_H = 1000
    const val NOISE = 6.0

    /** Positions used by the dark-card tests: three near, three far, all inside the zones. */
    val SIX = listOf(Pt(.2f, .8f), Pt(.5f, .8f), Pt(.8f, .8f), Pt(.3f, .25f), Pt(.6f, .25f), Pt(.85f, .25f))

    /** Loads a test-resource image (e.g. `cards/barbatos-front-300.png`) as BGR. */
    fun load(resource: String): Mat {
        val bytes = requireNotNull(RealCardTable::class.java.classLoader.getResourceAsStream(resource)) { "missing $resource" }
            .use { it.readBytes() }
        val buf = MatOfByte(*bytes)
        val img = Imgcodecs.imdecode(buf, Imgcodecs.IMREAD_COLOR)
        buf.release()
        check(!img.empty()) { "could not decode $resource" }
        return img
    }

    fun render(
        face: Mat?,
        positions: List<Pt>,
        lum: Double,
        gain: Double,
        cardLong: Double,
        seed: Long = 11L,
    ): Mat {
        val grey = Scalar(lum, lum, lum)
        val top = Mat(TABLE_H, TABLE_W, CvType.CV_8UC3, grey)
        if (face != null) {
            val ch = (cardLong * TABLE_H).roundToInt()
            val cw = (ch * 63.0 / 88.0).roundToInt()
            val card = Mat()
            Imgproc.resize(face, card, Size(cw.toDouble(), ch.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            for (p in positions) {
                val x = (p.x * TABLE_W).roundToInt() - cw / 2
                val y = (p.y * TABLE_H).roundToInt() - ch / 2
                val roi = top.submat(Rect(x, y, cw, ch))
                card.copyTo(roi)
                roi.release()
            }
            card.release()
        }

        val w = TABLE_W.toDouble(); val h = TABLE_H.toDouble()
        val src = MatOfPoint2f(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h))
        val dst = MatOfPoint2f(*testSetup.corners.map { Point(it.x.toDouble(), it.y.toDouble()) }.toTypedArray())
        val m = Imgproc.getPerspectiveTransform(src, dst)
        val frame = Mat(1440, 1920, CvType.CV_8UC3, grey)
        Imgproc.warpPerspective(top, frame, m, frame.size(), Imgproc.INTER_LINEAR, Core.BORDER_TRANSPARENT)

        Core.setRNGSeed(seed.toInt())
        val noise = Mat(frame.size(), CvType.CV_16SC3)
        Core.randn(noise, 0.0, NOISE)
        val f16 = Mat()
        frame.convertTo(f16, CvType.CV_16SC3)
        Core.add(f16, noise, f16)
        f16.convertTo(frame, CvType.CV_8UC3, gain) // saturating
        noise.release(); f16.release(); top.release(); src.release(); dst.release(); m.release()
        return frame
    }
}
