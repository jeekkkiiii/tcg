package com.gcgtracker.core.game

import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.cards.CardKind
import com.gcgtracker.core.persist.SavedGame
import com.gcgtracker.core.persist.SavedGameJson
import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.core.track.TableView
import com.gcgtracker.core.track.ZoneRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameSessionRestoreTest {
    private val zaku = CardDef("U-1", "Zaku II", CardKind.UNIT, 2, 3, "ST01")
    private val db = CardDb(listOf(zaku))
    private val setup = TableSetup(
        corners = listOf(Pt(0f, 0f), Pt(1000f, 0f), Pt(1000f, 700f), Pt(0f, 700f)),
        zoneA = ZoneRect(0f, .55f, 1f, 1f),
        zoneB = ZoneRect(0f, 0f, 1f, .45f),
        tableAspect = 1.6f,
    )
    private var now = 0L
    private fun det(x: Float, y: Float) = Detection(Pt(x, y), .08f, .057f, 0f)
    private fun GameSession.frame(vararg d: Detection) { onDetections(d.toList(), now); now += 100 }
    private fun GameSession.frames(n: Int, vararg d: Detection) = repeat(n) { frame(*d) }
    private fun GameSession.cards() = view.value.cards.map { it.card }

    private fun saved(vararg c: TableCard) = SavedGame(
        mapOf(Side.A to "Amuro", Side.B to "Char"), Side.B, 3, c.toList(),
        listOf(LogEntry(1, 5L, "T", "T: hello")),
    )
    private val zakuCard = TableCard(7, Side.A, .3f, .8f, card = zaku, damage = 1, permBuff = Buff(1, 0))

    @Test fun roundTripJson() {
        val s = saved(zakuCard)
        assertEquals(s, SavedGameJson.decode(SavedGameJson.encode(s)))
    }

    @Test fun saveKeepsOnlyIdentifiedNonIgnored() {
        val s = GameSession(db) { now }
        s.putCard(zakuCard)
        s.putCard(TableCard(8, Side.A, .5f, .8f))
        s.putCard(zakuCard.copy(trackId = 9, ignored = true))
        assertEquals(listOf(7), s.save().cards.map { it.trackId })
    }

    @Test fun restoredCardRelinksToDetectionAtSamePlace() {
        val s = GameSession(db) { now }
        s.setSetup(setup)
        s.restore(saved(zakuCard), now)
        assertEquals(TrackStatus.RESTORING, s.cards().single().status)
        s.frames(3, det(.31f, .8f))
        val c = s.cards().single()
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(zaku, c.card)
        assertEquals(1, c.damage)
        assertEquals(Buff(1, 0), c.permBuff)
        assertTrue(c.trackId > 7)
    }

    @Test fun unrelinkedBecomesLostAfter10s() {
        val s = GameSession(db) { now }
        s.setSetup(setup)
        s.restore(saved(zakuCard), now)
        now = 9_000; s.frame()
        assertEquals(TrackStatus.RESTORING, s.cards().single().status)
        now = 10_500; s.frame()
        assertEquals(TrackStatus.LOST, s.cards().single().status)
        assertEquals(zaku, s.cards().single().card)
    }

    @Test fun expiredCardWithFarTrackGetsNoSuggestion() {
        val s = GameSession(db) { now }
        s.setSetup(setup)
        s.restore(saved(zakuCard), now)
        s.frames(3, det(.4f, .8f)) // too far (.16) for auto relink, new track appears
        val n = s.cards().single { it.trackId != 7 }.trackId
        now = 11_000
        s.frame(det(.4f, .8f))
        assertEquals(TrackStatus.LOST, s.cards().single { it.trackId == 7 }.status)
        // .4 vs .3 in x is .16 away: out of reach, so no suggestion
        assertNull(s.cards().single { it.trackId == n }.suggestedLink)
    }

    @Test fun restoreThenSetSetupNoIdCollision() {
        val s = GameSession(db) { now }
        s.restore(saved(zakuCard, zakuCard.copy(trackId = 12, x = .7f)), now)
        s.setSetup(setup)
        s.frames(3, det(.5f, .8f))
        val ids = s.cards().map { it.trackId }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(s.cards().single { it.status == TrackStatus.VISIBLE }.trackId > 12)
        assertTrue(s.cards().count { it.status == TrackStatus.RESTORING } == 2)
    }

    @Test fun restoreAfterSetSetupKeepsIdsAboveRestored() {
        val s = GameSession(db) { now }
        s.setSetup(setup)
        s.restore(saved(zakuCard.copy(trackId = 40)), now)
        s.frames(3, det(.7f, .8f))
        assertTrue(s.cards().single { it.status == TrackStatus.VISIBLE }.trackId > 40)
    }

    @Test fun setSetupMidGameRestoresAndRelinks() {
        val s = GameSession(db) { now }
        s.setSetup(setup)
        s.frames(3, det(.6f, .8f))
        val id = s.cards().single().trackId
        assertTrue(s.apply(Command.Identify(id, "U-1"), "T").isSuccess)
        assertTrue(s.apply(Command.Damage(id, 2), "T").isSuccess)
        s.setSetup(setup.copy(corners = setup.corners.map { Pt(it.x + 1f, it.y) })) // redone, a pixel off
        assertEquals(TrackStatus.RESTORING, s.cards().single().status)
        s.frames(3, det(.61f, .8f))
        val c = s.cards().single()
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(2, c.damage)
        assertTrue(c.trackId > id)
    }

    @Test fun logTurnNamesRoundTrip() {
        val a = GameSession(db) { now }
        a.putCard(zakuCard)
        a.apply(Command.RenameSide(Side.A, "Amuro"), "T")
        a.apply(Command.EndTurn(), "T")
        val b = GameSession(db) { now }
        b.restore(SavedGameJson.decode(SavedGameJson.encode(a.save())), now)
        val v = b.view.value
        assertEquals(a.view.value.sideNames, v.sideNames)
        assertEquals(a.view.value.turn, v.turn)
        assertEquals(a.view.value.turnNumber, v.turnNumber)
        assertEquals(a.view.value.log, v.log)
        assertEquals(false, v.canUndo)
        assertEquals(TrackStatus.RESTORING, v.cards.single().card.status)
    }

    @Test
    fun viewReportsTheTableViewOfTheCurrentSetup() {
        val s = GameSession(db)
        assertEquals(TableView.PLAYER_SIDE, s.view.value.tableView)
        s.setSetup(setup.copy(view = TableView.TABLE_END))
        assertEquals(TableView.TABLE_END, s.view.value.tableView)
        s.setSetup(setup)
        assertEquals(TableView.PLAYER_SIDE, s.view.value.tableView)
    }
}
