package com.gcgtracker.app.table

import com.gcgtracker.core.game.CardView
import com.gcgtracker.core.game.Side
import com.gcgtracker.core.game.TableCard
import com.gcgtracker.core.game.TrackStatus
import com.gcgtracker.core.track.Pt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OverlayMapperTest {
    /** Table → image ×2 (here with "identity" geometry), then image → view +10. */
    private val mapper = OverlayMapper(
        tableToImage = { Pt(it.x * 2, it.y * 2) },
        imageToView = { Pt(it.x + 10, it.y + 10) },
    )

    private fun card(id: Int, x: Float, y: Float, status: TrackStatus = TrackStatus.VISIBLE) =
        CardView(TableCard(id, Side.A, x, y, status = status), null)

    @Test
    fun composesTransforms() {
        val p = mapper.toView(Pt(1f, 1f))
        assertEquals(12f, p.x, 1e-4f)
        assertEquals(12f, p.y, 1e-4f)
    }

    @Test
    fun hitTestPicksNearestWithinRadius() {
        // Views: card 1 at (30, 30), card 2 at (50, 30), card 3 at (210, 210).
        val cards = listOf(card(1, 10f, 10f), card(2, 20f, 10f), card(3, 100f, 100f))
        assertEquals(2, mapper.hitTest(Pt(44f, 30f), cards, radiusPx = 60f))
        assertEquals(1, mapper.hitTest(Pt(36f, 30f), cards, radiusPx = 60f))
        assertEquals(3, mapper.hitTest(Pt(200f, 200f), cards, radiusPx = 60f))
        // Too far from every card.
        assertNull(mapper.hitTest(Pt(130f, 130f), cards, radiusPx = 60f))
        assertNull(mapper.hitTest(Pt(44f, 30f), emptyList(), radiusPx = 60f))
        // Exactly on the radius still counts; just past it does not.
        assertEquals(1, mapper.hitTest(Pt(30f, 90f), cards.take(1), radiusPx = 60f))
        assertNull(mapper.hitTest(Pt(30f, 90.5f), cards.take(1), radiusPx = 60f))
    }

    @Test
    fun hitTestIgnoresHiddenCards() {
        val cards = listOf(
            card(1, 10f, 10f, TrackStatus.HIDDEN),
            card(2, 11f, 10f, TrackStatus.LOST),
            card(3, 12f, 10f, TrackStatus.RESTORING),
            card(4, 50f, 10f), // view (110, 30): 79 px from the finger
        )
        // Cards 1–3 sit right under the finger but are not on the video; card 4 is out of reach.
        assertNull(mapper.hitTest(Pt(31f, 30f), cards, radiusPx = 60f))
        assertEquals(4, mapper.hitTest(Pt(31f, 30f), cards, radiusPx = 100f))
    }
}
