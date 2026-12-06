package com.gcgtracker.vision

import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.core.track.ZoneRect
import org.opencv.core.Mat
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val testSetup = TableSetup(
    corners = SyntheticTable.DEFAULT_CORNERS,
    zoneA = ZoneRect(0f, .55f, 1f, 1f),
    zoneB = ZoneRect(0f, 0f, 1f, .45f),
    tableAspect = 1.6f,
)

class HomographyTest {
    @BeforeTest fun load() = OpenCvLoader.loadForJvm()

    @Test fun homographyRoundTrip() {
        val h = Homography(testSetup)
        for (p in listOf(Pt(700f, 500f), Pt(1000f, 900f), Pt(300f, 1250f), Pt(1700f, 1280f))) {
            val back = h.tableToImage(h.imageToTable(p))
            assertTrue(hypot(back.x - p.x, back.y - p.y) < 0.5f, "$p -> $back")
        }
    }

    @Test fun cornersMapToUnitSquare() {
        val h = Homography(testSetup)
        val expected = listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(1f, 1f), Pt(0f, 1f))
        testSetup.corners.zip(expected).forEach { (img, table) ->
            val t = h.imageToTable(img)
            assertTrue(abs(t.x - table.x) < 1e-3f && abs(t.y - table.y) < 1e-3f, "$img -> $t, expected $table")
        }
    }

    @Test fun warpHeightFollowsAspect() {
        assertEquals(1000, Homography(testSetup).warpHeight)
        assertEquals(500, Homography(testSetup, warpWidth = 800).warpHeight)
    }

    @Test fun warpProducesTopDownView() {
        val h = Homography(testSetup)
        val frame = SyntheticTable.render(listOf(SynthCard(.3f, .8f, 0f)), noise = 0.0)
        val dst = Mat()
        h.warp(frame, dst)
        assertEquals(h.warpWidth, dst.cols())
        assertEquals(h.warpHeight, dst.rows())
        val onCard = dst.get((.8 * h.warpHeight + 30).toInt(), (.3 * h.warpWidth).toInt()) // lower, white part
        val offCard = dst.get((.8 * h.warpHeight).toInt(), (.6 * h.warpWidth).toInt())
        assertTrue(onCard.average() > 200, "card face ${onCard.toList()}")
        assertTrue(offCard.average() < 100, "table ${offCard.toList()}")
        frame.release(); dst.release(); h.release()
    }

    @Test fun estimateTableAspectIsSaneForA45DegreeView() {
        val a = estimateTableAspect(SyntheticTable.DEFAULT_CORNERS)
        assertTrue(a > 1f, "aspect $a")
        assertTrue(abs(a - 1.6f) < 0.1f, "aspect $a")
    }
}
