package com.gcgtracker.core.game

import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.cards.CardKind
import com.gcgtracker.core.game.Command.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameSessionTest {
    private val zaku = CardDef("U-1", "Zaku II", CardKind.UNIT, 2, 3, "ST01")
    private val gundam = CardDef("U-2", "Gundam", CardKind.UNIT, 3, 4, "ST01")
    private val amuro = CardDef("P-1", "Amuro Ray", CardKind.PILOT, 2, 1, "ST01")
    private val exBase = CardDef("B-1", "EX Base", CardKind.EX_BASE, 0, 3, "ST01")
    private val db = CardDb(listOf(zaku, gundam, amuro, exBase))

    private fun session() = GameSession(db) { 1000L }
    private fun GameSession.card(id: Int) = view.value.cards.single { it.card.trackId == id }.card
    private fun GameSession.ok(c: Command, who: String = "T") = assertTrue(apply(c, who).isSuccess, "$c")

    private fun withCards(): GameSession {
        val s = session()
        s.putCard(TableCard(1, Side.A, .1f, .1f))
        s.putCard(TableCard(2, Side.B, .9f, .9f))
        s.ok(Identify(1, "U-1"))
        s.ok(Identify(2, "U-2"))
        return s
    }

    @Test fun damageClampsAtZero() {
        val s = withCards()
        s.apply(Damage(1, -5), "T")
        assertEquals(0, s.card(1).damage)
        s.ok(Damage(1, 2))
        s.ok(Damage(1, -5))
        assertEquals(0, s.card(1).damage)
    }

    @Test fun endTurnClearsOnlyTurnBuffsBothSides() {
        val s = withCards()
        s.ok(AddBuff(1, 1, 0, permanent = true)); s.ok(AddBuff(1, 0, 2, permanent = false))
        s.ok(AddBuff(2, 1, 1, permanent = false)); s.ok(Damage(2, 1))
        s.ok(EndTurn())
        assertEquals(Buff(1, 0), s.card(1).permBuff)
        assertEquals(Buff(), s.card(1).turnBuff)
        assertEquals(Buff(), s.card(2).turnBuff)
        assertEquals(1, s.card(2).damage)
        assertEquals(Side.B, s.view.value.turn)
        assertEquals(1, s.view.value.turnNumber)
        s.ok(EndTurn())
        assertEquals(Side.A, s.view.value.turn)
        assertEquals(2, s.view.value.turnNumber)
        s.ok(Undo)
        assertEquals(Side.B, s.view.value.turn)
        assertEquals(1, s.view.value.turnNumber)
    }

    @Test fun undoRevertsLastAndKeepsPosition() {
        val s = withCards()
        s.ok(Damage(1, 2))
        s.putCard(s.card(1).copy(x = .7f))
        s.ok(Undo)
        assertEquals(0, s.card(1).damage)
        assertEquals(.7f, s.card(1).x)
    }

    @Test fun undoWithEmptyStackFails() {
        val s = session()
        assertTrue(s.apply(Undo, "T").isFailure)
        assertEquals(0L, s.view.value.version)
    }

    @Test fun undoAfterRemovedRestoresAsHidden() {
        val s = withCards()
        s.ok(Damage(1, 2))
        s.ok(ConfirmRemoved(1))
        assertTrue(s.view.value.cards.none { it.card.trackId == 1 })
        s.ok(Undo)
        assertEquals(TrackStatus.HIDDEN, s.card(1).status)
        assertEquals(2, s.card(1).damage)
        assertEquals(zaku, s.card(1).card)
    }

    @Test fun pilotOnBaseRejected() {
        val s = session()
        s.putCard(TableCard(1, Side.A, .5f, .5f))
        s.ok(Identify(1, "B-1"))
        assertTrue(s.apply(SetPilot(1, "P-1"), "T").isFailure)
    }

    @Test fun pilotPairingAndRemoval() {
        val s = withCards()
        s.ok(SetPilot(1, "P-1"))
        assertEquals(4, s.view.value.cards.first().stats!!.ap)
        assertEquals("T: paired Amuro Ray with Zaku II", s.view.value.log[0].text)
        s.ok(SetPilot(1, null))
        assertNull(s.card(1).pilot)
        assertEquals("T: removed pilot from Zaku II", s.view.value.log[0].text)
        assertTrue(s.apply(SetPilot(1, "U-2"), "T").isFailure)
    }

    @Test fun logNamesAuthor() {
        val s = withCards()
        s.ok(Damage(1, 2), "P2")
        assertEquals("P2: Zaku II −2 HP", s.view.value.log[0].text)
        assertEquals("P2", s.view.value.log[0].who)
    }

    @Test fun logTexts() {
        val s = withCards()
        s.ok(Damage(1, 3)); s.ok(Damage(1, -1))
        assertEquals("T: Zaku II +1 HP", s.view.value.log[0].text)
        s.ok(AddBuff(1, 1, 0, false))
        assertEquals("T: Zaku II +1 AP this turn", s.view.value.log[0].text)
        s.ok(AddBuff(1, -1, 2, true))
        assertEquals("T: Zaku II −1 AP +2 HP permanently", s.view.value.log[0].text)
        s.ok(SetRested(1, true)); assertEquals("T: rested Zaku II", s.view.value.log[0].text)
        s.ok(SetRested(1, false)); assertEquals("T: set Zaku II active", s.view.value.log[0].text)
        s.ok(SetRested(1, null)); assertEquals("T: Zaku II rested: auto", s.view.value.log[0].text)
        s.ok(Identify(1, "U-2")); assertEquals("T: changed Zaku II to Gundam", s.view.value.log[0].text)
        s.ok(EndTurn()); assertEquals("T: ended turn", s.view.value.log[0].text)
        s.ok(Undo); assertEquals("T: undid “ended turn”", s.view.value.log[0].text)
        s.ok(RenameSide(Side.A, "Ann")); assertEquals("T: renamed Player A to Ann", s.view.value.log[0].text)
        assertEquals("Ann", s.view.value.sideNames[Side.A])
    }

    @Test fun identifyKeepsStatsOnChange() {
        val s = withCards()
        s.ok(Damage(1, 2)); s.ok(SetPilot(1, "P-1")); s.ok(AddBuff(1, 0, 1, true))
        s.ok(Identify(1, "U-2"))
        val c = s.card(1)
        assertEquals(gundam, c.card); assertEquals(2, c.damage)
        assertEquals(amuro, c.pilot); assertEquals(Buff(0, 1), c.permBuff)
    }

    @Test fun identifyRejectsBadIds() {
        val s = withCards()
        assertTrue(s.apply(Identify(1, "P-1"), "T").isFailure)
        assertTrue(s.apply(Identify(1, "nope"), "T").isFailure)
        assertTrue(s.apply(Identify(99, "U-1"), "T").isFailure)
    }

    @Test fun customCard() {
        val s = session()
        s.putCard(TableCard(5, Side.A, .5f, .5f))
        s.ok(IdentifyCustom(5, "Mystery", 2, 3, isBase = false))
        val c = s.card(5).card!!
        assertEquals("CUSTOM", c.set); assertEquals(CardKind.UNIT, c.kind)
        assertTrue(c.id.startsWith("custom-5-"))
        assertEquals("T: added custom card Mystery (AP 2 / HP 3)", s.view.value.log[0].text)
    }

    @Test fun unidentifiedEditsFail() {
        val s = session()
        s.putCard(TableCard(1, Side.A, .5f, .5f))
        assertTrue(s.apply(Damage(1, 1), "T").isFailure)
        assertTrue(s.apply(AddBuff(1, 1, 0, false), "T").isFailure)
        assertTrue(s.apply(SetRested(1, true), "T").isFailure)
        s.ok(Ignore(1))
        assertEquals("T: ignored Unknown card", s.view.value.log[0].text)
        assertTrue(s.view.value.cards.isEmpty())
    }

    @Test fun deltaZeroFailsAndLogsNothing() {
        val s = withCards()
        val v = s.view.value
        assertTrue(s.apply(Damage(1, 0), "T").isFailure)
        assertEquals(v, s.view.value)
    }

    @Test fun keepHiddenAndLink() {
        val s = withCards()
        s.putCard(s.card(1).copy(status = TrackStatus.LOST))
        s.ok(KeepHidden(1))
        assertEquals(TrackStatus.HIDDEN, s.card(1).status)
        assertTrue(s.apply(KeepHidden(2), "T").isFailure)
        s.ok(Damage(1, 2))
        s.putCard(TableCard(7, Side.A, .3f, .3f, suggestedLink = 1))
        s.ok(LinkLost(7, 1))
        assertTrue(s.view.value.cards.none { it.card.trackId == 1 })
        val n = s.card(7)
        assertEquals(zaku, n.card); assertEquals(2, n.damage); assertNull(n.suggestedLink)
        assertEquals("T: re-linked Zaku II", s.view.value.log[0].text)
        assertTrue(s.apply(LinkLost(7, 2), "T").isFailure) // 2 is VISIBLE
        s.ok(Undo)
        assertNotNull(s.view.value.cards.find { it.card.trackId == 1 })
        assertNull(s.card(7).card)
    }

    @Test fun newGameResetsStatsKeepsTracks() {
        val s = withCards()
        s.ok(Damage(1, 2))
        s.putCard(TableCard(3, Side.A, .2f, .2f, status = TrackStatus.LOST))
        s.ok(EndTurn())
        s.ok(NewGame)
        val c = s.card(1)
        assertNull(c.card); assertEquals(0, c.damage)
        assertTrue(s.view.value.cards.none { it.card.trackId == 3 })
        assertTrue(s.view.value.log.isEmpty())
        assertEquals(Side.A, s.view.value.turn); assertEquals(1, s.view.value.turnNumber)
        assertFalse(s.view.value.canUndo)
    }

    @Test fun unknownTrackFails() {
        val s = session()
        val v = s.view.value.version
        assertTrue(s.apply(Damage(99, 1), "T").isFailure)
        assertEquals(v, s.view.value.version)
    }

    @Test fun logCappedAt50NewestFirst() {
        val s = withCards()
        repeat(60) { s.ok(Damage(1, 1)) }
        assertEquals(50, s.view.value.log.size)
        assertTrue(s.view.value.log[0].seq > s.view.value.log[1].seq)
    }

    @Test fun identifyAsBaseDropsPilotAndUndoRestores() {
        val s = withCards()
        s.ok(SetPilot(1, "P-1")); s.ok(SetRested(1, true))
        s.ok(Identify(1, "B-1"))
        assertNull(s.card(1).pilot); assertNull(s.card(1).restedOverride)
        s.ok(Undo)
        assertEquals(amuro, s.card(1).pilot); assertEquals(zaku, s.card(1).card)
        assertEquals(true, s.card(1).restedOverride)
        s.ok(IdentifyCustom(1, "Fort", 0, 5, isBase = true))
        assertNull(s.card(1).pilot)
    }

    @Test fun customRejectsBadStats() {
        val s = withCards()
        val v = s.view.value
        assertTrue(s.apply(IdentifyCustom(1, "X", -1, 3, false), "T").isFailure)
        assertTrue(s.apply(IdentifyCustom(1, "X", 1, 0, false), "T").isFailure)
        assertEquals(v, s.view.value)
    }

    @Test fun undoEndTurnRestoresBuffsAndTurn() {
        val s = withCards()
        s.ok(AddBuff(1, 1, 0, false)); s.ok(AddBuff(2, 0, 2, false))
        s.ok(EndTurn()); s.ok(EndTurn())
        assertEquals(2, s.view.value.turnNumber)
        s.ok(Undo)
        assertEquals(Side.B, s.view.value.turn); assertEquals(1, s.view.value.turnNumber)
        s.ok(Undo)
        assertEquals(Side.A, s.view.value.turn); assertEquals(1, s.view.value.turnNumber)
        assertEquals(Buff(1, 0), s.card(1).turnBuff); assertEquals(Buff(0, 2), s.card(2).turnBuff)
    }

    @Test fun undoIdentifyChangeRestoresCard() {
        val s = withCards()
        s.ok(Damage(1, 2)); s.ok(AddBuff(1, 0, 1, true))
        s.ok(Identify(1, "U-2"))
        s.ok(Undo)
        val c = s.card(1)
        assertEquals(zaku, c.card); assertEquals(2, c.damage); assertEquals(Buff(0, 1), c.permBuff)
    }

    @Test fun commandJsonRoundTrip() {
        val j = GameJson.json
        assertEquals(Damage(1, 2), j.decodeFromString<Command>("""{"type":"damage","trackId":1,"delta":2}"""))
        for (c in listOf<Command>(EndTurn(), Undo, NewGame, SetPilot(1, null), LinkLost(1, 2), RenameSide(Side.B, "x"))) {
            assertEquals(c, j.decodeFromString<Command>(j.encodeToString<Command>(c)))
        }
        assertEquals("""{"type":"endTurn"}""", j.encodeToString<Command>(EndTurn()))
    }

    // ---- F5: input limits ----

    @Test fun renameSideTrimsAndCapsAt24() {
        val s = withCards()
        s.ok(RenameSide(Side.A, "  " + "x".repeat(30) + "  "))
        assertEquals("x".repeat(24), s.view.value.sideNames[Side.A])
        assertTrue(s.apply(RenameSide(Side.B, "   "), "T").isFailure)
    }

    @Test fun customNameTrimsAndCapsAt40() {
        val s = session()
        s.putCard(TableCard(5, Side.A, .5f, .5f))
        s.ok(IdentifyCustom(5, " " + "y".repeat(50), 1, 1, isBase = false))
        assertEquals("y".repeat(40), s.card(5).card!!.name)
        assertTrue(s.apply(IdentifyCustom(5, "  ", 1, 1, isBase = false), "T").isFailure)
    }

    @Test fun damageAndBuffsAreClamped() {
        val s = withCards()
        s.ok(Damage(1, 1_000_000))
        assertEquals(99, s.card(1).damage)
        repeat(12) { s.apply(Damage(1, Int.MAX_VALUE), "T") }
        assertEquals(999, s.card(1).damage)
        assertTrue(s.apply(Damage(1, 5), "T").isFailure, "no change at the cap")
        s.ok(AddBuff(1, Int.MAX_VALUE, Int.MIN_VALUE, permanent = true))
        assertEquals(Buff(99, -99), s.card(1).permBuff)
        assertEquals("T: Zaku II +99 AP −99 HP permanently", s.view.value.log[0].text)
        s.ok(AddBuff(1, -99, 0, permanent = true))
        s.ok(AddBuff(1, -99, 0, permanent = true))
        assertEquals(Buff(-99, -99), s.card(1).permBuff)
        assertTrue(s.apply(AddBuff(1, -1, -1, permanent = true), "T").isFailure, "no change at the floor")
        repeat(12) { s.apply(AddBuff(1, 0, 99, permanent = false), "T") }
        assertEquals(Buff(0, 999), s.card(1).turnBuff)
        assertTrue(s.apply(AddBuff(1, 0, 1, permanent = false), "T").isFailure, "no change at the cap")
    }

    @Test fun linkLostNeedsAnUnidentifiedNewCard() {
        val s = withCards()
        s.putCard(s.card(1).copy(status = TrackStatus.LOST))
        val v = s.view.value
        assertTrue(s.apply(LinkLost(2, 1), "T").isFailure) // 2 is a Gundam
        assertEquals(v, s.view.value)
        s.putCard(TableCard(7, Side.A, .3f, .3f))
        s.ok(LinkLost(7, 1))
    }

    @Test fun endTurnWithStaleExpectedTurnFails() {
        val s = withCards()
        s.ok(EndTurn(expectedTurn = Side.A))
        assertEquals(Side.B, s.view.value.turn)
        val v = s.view.value
        val r = s.apply(EndTurn(expectedTurn = Side.A), "T") // a second tap on a stale screen
        assertEquals("turn already ended", r.exceptionOrNull()?.message)
        assertEquals(v, s.view.value)
        s.ok(EndTurn()) // no expectation: always ends
        assertEquals(Side.A, s.view.value.turn)
        val j = GameJson.json
        assertEquals(EndTurn(), j.decodeFromString<Command>("""{"type":"endTurn"}"""))
        assertEquals(EndTurn(Side.B), j.decodeFromString<Command>("""{"type":"endTurn","expectedTurn":"B"}"""))
    }
}
