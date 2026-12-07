package com.gcgtracker.app.setup

import com.gcgtracker.core.game.Command
import com.gcgtracker.core.game.Side
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableView
import com.gcgtracker.core.track.ZoneRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupLogicTest {
    private fun assertRect(e: ZoneRect, a: ZoneRect) {
        listOf(e.left to a.left, e.top to a.top, e.right to a.right, e.bottom to a.bottom).forEach { (x, y) ->
            assertEquals(x, y, 1e-4f, "expected $e, got $a")
        }
    }

    @Test
    fun defaultCornersInsetFifteenPercent() {
        val expected = listOf(Pt(300f, 210f), Pt(1700f, 210f), Pt(1700f, 1190f), Pt(300f, 1190f))
        expected.zip(SetupLogic.defaultCorners(2000, 1400)).forEach { (e, a) ->
            assertEquals(e.x, a.x, 1e-3f)
            assertEquals(e.y, a.y, 1e-3f)
        }
    }

    @Test
    fun cornersClampToImage() {
        assertEquals(Pt(0f, 1440f), SetupLogic.clampToImage(Pt(-5f, 2000f), 1920, 1440))
        assertEquals(Pt(10f, 20f), SetupLogic.clampToImage(Pt(10f, 20f), 1920, 1440))
    }

    @Test
    fun nearestHandleWithinRadius() {
        val pts = listOf(Pt(0f, 0f), Pt(100f, 0f), Pt(100f, 100f), Pt(0f, 100f))
        assertEquals(2, SetupLogic.nearestHandle(pts, Pt(90f, 95f), radius = 30f))
        assertNull(SetupLogic.nearestHandle(pts, Pt(50f, 50f), radius = 30f))
    }

    @Test
    fun defaultZonesAreHalvesInsetThreePercent() {
        assertRect(ZoneRect(0.03f, 0.53f, 0.97f, 0.97f), SetupLogic.DEFAULT_ZONE_A)
        assertRect(ZoneRect(0.03f, 0.03f, 0.97f, 0.47f), SetupLogic.DEFAULT_ZONE_B)
    }

    @Test
    fun aspectIsClampedToSliderRange() {
        assertEquals(0.8f, SetupLogic.clampAspect(0.2f))
        assertEquals(2.5f, SetupLogic.clampAspect(9f))
        assertEquals(1.4f, SetupLogic.clampAspect(1.4f))
        assertEquals(1.4f, SetupLogic.clampAspect(Float.NaN), "NaN falls back to a sane default")
    }

    @Test
    fun zoneHitTestPrefersCornerHandlesThenBody() {
        val r = ZoneRect(0.1f, 0.5f, 0.9f, 0.9f)
        // A 1000 × 500 px box: the handle radius is 30 px.
        val hit = { x: Float, y: Float -> SetupLogic.hitZone(r, Pt(x, y), 1000f, 500f, 30f) }
        assertEquals(SetupLogic.ZoneHandle.TOP_LEFT, hit(0.11f, 0.52f))
        assertEquals(SetupLogic.ZoneHandle.BOTTOM_RIGHT, hit(0.92f, 0.93f))
        assertEquals(SetupLogic.ZoneHandle.BODY, hit(0.5f, 0.7f))
        assertNull(hit(0.5f, 0.2f))
    }

    @Test
    fun movingAZoneKeepsItsSizeAndStaysOnTheTable() {
        val r = ZoneRect(0.1f, 0.5f, 0.5f, 0.9f)
        assertRect(ZoneRect(0.2f, 0.4f, 0.6f, 0.8f), SetupLogic.dragZone(r, SetupLogic.ZoneHandle.BODY, 0.1f, -0.1f))
        assertRect(ZoneRect(0.6f, 0.6f, 1f, 1f), SetupLogic.dragZone(r, SetupLogic.ZoneHandle.BODY, 0.9f, 0.9f))
        assertRect(ZoneRect(0f, 0f, 0.4f, 0.4f), SetupLogic.dragZone(r, SetupLogic.ZoneHandle.BODY, -1f, -1f))
    }

    @Test
    fun resizingMovesOneCornerWithinBoundsAndMinimumSize() {
        val r = ZoneRect(0.1f, 0.5f, 0.5f, 0.9f)
        assertRect(ZoneRect(0.1f, 0.5f, 0.6f, 0.95f), SetupLogic.dragZone(r, SetupLogic.ZoneHandle.BOTTOM_RIGHT, 0.1f, 0.05f))
        assertRect(ZoneRect(0f, 0f, 0.5f, 0.9f), SetupLogic.dragZone(r, SetupLogic.ZoneHandle.TOP_LEFT, -1f, -1f))
        // Dragging past the opposite corner stops at the minimum size.
        val min = SetupLogic.MIN_ZONE
        assertRect(
            ZoneRect(0.1f, 0.9f - min, 0.1f + min, 0.9f),
            SetupLogic.dragZone(r, SetupLogic.ZoneHandle.TOP_RIGHT, -1f, 1f),
        )
    }

    @Test
    fun renameOnlyChangedNonBlankNames() {
        val current = mapOf(Side.A to "Player A", Side.B to "Player B")
        assertTrue(SetupLogic.renameCommands(current, "Player A", " Player B ").isEmpty())
        assertEquals(
            listOf<Command>(Command.RenameSide(Side.B, "Ana")),
            SetupLogic.renameCommands(current, "  ", "Ana "),
        )
        assertEquals(
            listOf<Command>(Command.RenameSide(Side.A, "Kai"), Command.RenameSide(Side.B, "Ana")),
            SetupLogic.renameCommands(current, "Kai", "Ana"),
        )
    }

    @Test
    fun playerSideDefaultsAreLowerAndUpperHalves() {
        val (a, b) = SetupLogic.defaultZones(TableView.PLAYER_SIDE, aOnLeft = true)
        assertRect(SetupLogic.DEFAULT_ZONE_A, a)
        assertRect(SetupLogic.DEFAULT_ZONE_B, b)
    }

    @Test
    fun endViewDefaultsPutLeftPlayerInLeftHalf() {
        val (a, b) = SetupLogic.defaultZones(TableView.TABLE_END, aOnLeft = true)
        assertRect(ZoneRect(0.03f, 0.03f, 0.47f, 0.97f), a)
        assertRect(ZoneRect(0.53f, 0.03f, 0.97f, 0.97f), b)
    }

    @Test
    fun endViewDefaultsSwapWhenBIsOnTheLeft() {
        val (a, b) = SetupLogic.defaultZones(TableView.TABLE_END, aOnLeft = false)
        assertRect(ZoneRect(0.53f, 0.03f, 0.97f, 0.97f), a)
        assertRect(ZoneRect(0.03f, 0.03f, 0.47f, 0.97f), b)
    }
}
