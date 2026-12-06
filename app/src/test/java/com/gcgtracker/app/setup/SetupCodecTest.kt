package com.gcgtracker.app.setup

import com.gcgtracker.core.game.GameJson
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.core.track.ZoneRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupCodecTest {
    private val table = TableSetup(
        corners = listOf(Pt(100f, 100f), Pt(1800f, 120f), Pt(1850f, 1300f), Pt(60f, 1280f)),
        zoneA = SetupLogic.DEFAULT_ZONE_A,
        zoneB = SetupLogic.DEFAULT_ZONE_B,
        tableAspect = 1.6f,
    )

    @Test
    fun roundTripsWithImageSize() {
        val saved = SavedSetup(table, ImageSize(1920, 1440))
        assertEquals(saved, SetupCodec.decode(SetupCodec.encode(saved)))
    }

    @Test
    fun plainTableSetupFromEarlierBuildsHasNoSize() {
        val legacy = GameJson.json.encodeToString(TableSetup.serializer(), table)
        val decoded = SetupCodec.decode(legacy)
        assertEquals(table, decoded.setup)
        assertNull(decoded.imageSize)
    }

    @Test
    fun rejectsInvalidSetups() {
        val bad = listOf(
            table.copy(corners = table.corners.take(3)),
            table.copy(tableAspect = 0f),
            table.copy(zoneA = ZoneRect(0.5f, 0.5f, 0.4f, 0.9f)),
        )
        for (t in bad) {
            assertFailsWith<IllegalArgumentException> { SetupCodec.decode(SetupCodec.encode(SavedSetup(t, ImageSize(1920, 1440)))) }
        }
        assertFailsWith<IllegalArgumentException> { SetupCodec.decode(SetupCodec.encode(SavedSetup(table, ImageSize(0, 1440)))) }
        assertFailsWith<Exception> { SetupCodec.decode("{\"setup\": 3}") }
    }

    @Test
    fun cameraMatchesOnlyTheSizeTheCornersWereTappedIn() {
        val tapped = ImageSize(1920, 1440)
        assertTrue(SetupLogic.cameraMatches(tapped, ImageSize(1920, 1440)))
        assertFalse(SetupLogic.cameraMatches(tapped, ImageSize(1440, 1920)), "rotated to portrait")
        assertFalse(SetupLogic.cameraMatches(tapped, ImageSize(1600, 1200)), "different resolution")
        assertTrue(SetupLogic.cameraMatches(tapped, null), "no frame yet: nothing to compare")
        assertTrue(SetupLogic.cameraMatches(null, ImageSize(1600, 1200)), "size unknown (older setup file)")
    }
}
