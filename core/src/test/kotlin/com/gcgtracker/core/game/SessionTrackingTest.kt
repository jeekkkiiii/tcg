package com.gcgtracker.core.game

import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.cards.CardKind
import com.gcgtracker.core.game.Command.*
import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.core.track.ZoneRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionTrackingTest {
    private val zaku = CardDef("U-1", "Zaku II", CardKind.UNIT, 2, 3, "ST01")
    private val db = CardDb(listOf(zaku))
    private val setup = TableSetup(
        corners = listOf(Pt(0f, 0f), Pt(1000f, 0f), Pt(1000f, 700f), Pt(0f, 700f)),
        zoneA = ZoneRect(0f, .55f, 1f, 1f),
        zoneB = ZoneRect(0f, 0f, 1f, .45f),
        tableAspect = 1.6f,
    )

    /** A redone setup: the same table with the corners tapped a pixel off. */
    private val setup2 = setup.copy(corners = setup.corners.map { Pt(it.x + 1f, it.y) })

    private var now = 0L
    private fun session() = GameSession(db) { now }.also { it.setSetup(setup) }
    private fun det(x: Float, y: Float, deg: Float = 0f) = Detection(Pt(x, y), .08f, .057f, deg)
    private fun GameSession.frame(vararg d: Detection) { onDetections(d.toList(), now); now += 100 }
    private fun GameSession.frames(n: Int, vararg d: Detection) = repeat(n) { frame(*d) }
    private fun GameSession.cards() = view.value.cards.map { it.card }
    private fun GameSession.card(id: Int) = cards().single { it.trackId == id }
    private fun GameSession.ok(c: Command) = assertTrue(apply(c, "T").isSuccess, "$c")

    /**
     * Confirms one card at (x, y) and returns its track id. Cards not in [stay] are unseen
     * meanwhile; a card unseen for a while is "lifted", and one put down near it may continue it.
     */
    private fun GameSession.place(x: Float, y: Float, vararg stay: Detection): Int {
        val before = cards().map { it.trackId }.toSet()
        frames(3, det(x, y), *stay)
        return cards().single { it.trackId !in before }.trackId
    }

    /** Moves a card from x0 to x1 in steps of .02 per frame, then holds it still for 5 frames. */
    private fun GameSession.slide(x0: Float, x1: Float, y: Float, deg: Float = 0f) {
        val n = Math.round((x1 - x0) / .02f)
        for (i in 1..n) frame(det(x0 + (x1 - x0) * i / n, y, deg))
        frames(5, det(x1, y, deg))
    }

    /** No detections for longer than the grace period. */
    private fun GameSession.passGrace() = frames(32)

    @Test fun appearedAddsVisibleCardWithoutLogOrUndo() {
        val s = session()
        val v0 = s.view.value.version
        s.frames(2, det(.5f, .8f))
        assertEquals(v0, s.view.value.version, "tentative tracks must not bump the version")
        s.frame(det(.5f, .8f))
        val c = s.cards().single()
        assertEquals(Side.A, c.side)
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(.5f, c.x, 1e-4f)
        assertEquals(.8f, c.y, 1e-4f)
        assertNull(c.card)
        assertEquals(v0 + 1, s.view.value.version)
        assertTrue(s.view.value.log.isEmpty())
        assertFalse(s.view.value.canUndo)
        // Steady frames change nothing and do not bump.
        s.frames(5, det(.5f, .8f))
        assertEquals(v0 + 1, s.view.value.version)
    }

    @Test fun movedAndRestedUpdateCard() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.slide(.5f, .6f, .8f, 90f)
        val c = s.card(id)
        assertEquals(.6f, c.x, .011f)
        assertTrue(c.detectedRested)
        assertTrue(c.rested)
        assertTrue(s.view.value.log.isEmpty())
        assertFalse(s.view.value.canUndo)
    }

    @Test fun noSetupMeansNoTracking() {
        val s = GameSession(db) { now }
        s.frames(5, det(.5f, .8f))
        assertTrue(s.cards().isEmpty())
        assertEquals(0L, s.view.value.version)
    }

    @Test fun lostIdentifiedCardPromptsInsteadOfDeleting() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.ok(Identify(id, "U-1"))
        s.ok(Damage(id, 2))
        s.passGrace()
        val c = s.card(id)
        assertEquals(TrackStatus.LOST, c.status)
        assertEquals(zaku, c.card)
        assertEquals(2, c.damage)
        assertEquals(2, s.view.value.log.size, "tracker changes are not logged")
    }

    @Test fun lostUnknownCardDisappears() {
        val s = session()
        s.place(.5f, .8f)
        s.passGrace()
        assertTrue(s.cards().isEmpty())
    }

    @Test fun lostIgnoredCardIsDeletedSilently() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.ok(Identify(id, "U-1"))
        s.ok(Ignore(id))
        val logSize = s.view.value.log.size
        s.passGrace()
        assertTrue(s.cards().isEmpty())
        assertEquals(logSize, s.view.value.log.size)
        // It is really gone, not merely filtered out of the view: undoing the Ignore has nothing to restore into place.
        s.ok(Undo)
        assertEquals(TrackStatus.HIDDEN, s.card(id).status)
    }

    @Test fun newCardNearLostGetsSuggestion() {
        val s = session()
        val zakuId = s.place(.5f, .8f)
        s.ok(Identify(zakuId, "U-1"))
        s.passGrace()
        assertEquals(TrackStatus.LOST, s.card(zakuId).status)
        val newId = s.place(.52f, .8f)
        assertTrue(newId != zakuId)
        assertEquals(zakuId, s.card(newId).suggestedLink)
    }

    @Test fun noSuggestionWhenFarOrForVisible() {
        val s = session()
        val visible = s.place(.1f, .8f)
        val zakuId = s.place(.5f, .8f, det(.1f, .8f))
        s.ok(Identify(zakuId, "U-1"))
        s.frames(32, det(.1f, .8f)) // zaku lost, the other stays visible
        assertEquals(TrackStatus.LOST, s.card(zakuId).status)
        val far = s.place(.8f, .8f, det(.1f, .8f)) // .3 away > 1.5 × .08
        assertNull(s.card(far).suggestedLink)
        val nearVisible = s.place(.15f, .8f, det(.1f, .8f), det(.8f, .8f)) // .08 table-height units from a VISIBLE card: not a candidate
        assertNull(s.card(nearVisible).suggestedLink)
        assertEquals(TrackStatus.VISIBLE, s.card(visible).status)
    }

    @Test fun suggestionPicksNearestLostOrHidden() {
        val s = session()
        val a = s.place(.55f, .72f)
        val b = s.place(.58f, .8f)
        s.ok(Identify(a, "U-1")); s.ok(Identify(b, "U-1"))
        s.passGrace()
        s.ok(KeepHidden(b))
        val n = s.place(.55f, .8f) // .08 from a, .048 from b (table-height units): both within 1.5 × .08
        assertEquals(TrackStatus.LOST, s.card(a).status)
        assertEquals(b, s.card(n).suggestedLink)
    }

    @Test fun linkLostMovesStats() {
        val s = session()
        val zakuId = s.place(.5f, .8f)
        s.ok(Identify(zakuId, "U-1"))
        s.ok(Damage(zakuId, 2))
        s.passGrace()
        val newId = s.place(.52f, .8f)
        s.ok(LinkLost(newId, zakuId))
        val c = s.cards().single()
        assertEquals(newId, c.trackId)
        assertEquals(zaku, c.card)
        assertEquals(2, c.damage)
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertNull(c.suggestedLink)
        // The re-linked card keeps following the tracker.
        s.slide(.52f, .6f, .8f)
        assertEquals(.6f, s.card(newId).x, .011f)
    }

    @Test fun restoringCardIsLinkedAutomatically() {
        val s = GameSession(db) { now }
        s.putCard(TableCard(7, Side.A, .3f, .8f, status = TrackStatus.RESTORING, card = zaku, damage = 1))
        s.setSetup(setup)
        assertEquals(TrackStatus.RESTORING, s.card(7).status)
        s.frames(3, det(.31f, .8f))
        val c = s.cards().single()
        assertTrue(c.trackId > 7, "new track ids never collide with existing ones")
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(zaku, c.card)
        assertEquals(1, c.damage)
        assertEquals(.31f, c.x, 1e-4f)
    }

    @Test fun setSetupDropsUnknownAndRestoresIdentified() {
        val s = session()
        val unknown = s.place(.2f, .8f)
        val known = s.place(.6f, .8f)
        s.ok(Identify(known, "U-1"))
        s.setSetup(setup2)
        assertTrue(s.cards().none { it.trackId == unknown })
        assertEquals(TrackStatus.RESTORING, s.card(known).status)
        assertEquals(zaku, s.card(known).card)
        // The same physical card is now a new track that re-attaches to the restoring one.
        val again = s.place(.6f, .8f)
        assertTrue(again > known)
        assertEquals(zaku, s.card(again).card)
        assertTrue(s.cards().none { it.trackId == known })
    }

    @Test fun relinkDistanceIsAspectAware() {
        val s = session()
        val zakuId = s.place(.5f, .8f)
        s.ok(Identify(zakuId, "U-1"))
        s.passGrace()
        val beside = s.place(.58f, .8f) // .08 in x = .128 table-height units > 1.5 × .08
        assertNull(s.card(beside).suggestedLink)
        val below = s.place(.5f, .72f) // .08 in y = .08 table-height units
        assertEquals(zakuId, s.card(below).suggestedLink)
    }

    @Test fun lostCardSuggestsItselfToCardPutBackNearby() {
        val s = session()
        val old = s.place(.5f, .8f)
        s.ok(Identify(old, "U-1"))
        // Lifted and put back slightly off: a new track appears while the old one is still in grace.
        val new = s.place(.535f, .8f)
        assertEquals(TrackStatus.VISIBLE, s.card(old).status)
        assertNull(s.card(new).suggestedLink)
        s.frames(32, det(.535f, .8f))
        assertEquals(TrackStatus.LOST, s.card(old).status)
        assertEquals(old, s.card(new).suggestedLink)
        assertTrue(s.view.value.log.size == 1, "still not logged")
    }

    @Test fun lostCardDoesNotSuggestToFarOrIdentifiedOrAlreadySuggestedCards() {
        val s = session()
        val old = s.place(.5f, .8f)
        s.ok(Identify(old, "U-1"))
        val far = s.place(.6f, .8f, det(.5f, .8f))                    // .16 table-height units away
        val known = s.place(.5f, .72f, det(.5f, .8f), det(.6f, .8f))  // near, but identified
        s.ok(Identify(known, "U-1"))
        s.frames(32, det(.6f, .8f), det(.5f, .72f))
        assertEquals(TrackStatus.LOST, s.card(old).status)
        assertNull(s.card(far).suggestedLink)
        assertNull(s.card(known).suggestedLink)
    }

    @Test fun keepHiddenSuggestsToNearbyCardAndUndoRevertsIt() {
        val s = session()
        val old = s.place(.5f, .8f)
        s.ok(Identify(old, "U-1"))
        s.passGrace()
        s.putCard(TableCard(99, Side.A, .52f, .8f))
        s.ok(KeepHidden(old))
        assertEquals(TrackStatus.HIDDEN, s.card(old).status)
        assertEquals(old, s.card(99).suggestedLink)
        s.ok(Undo)
        assertNull(s.card(99).suggestedLink)
    }

    private fun GameSession.assertNoDanglingLinks() {
        val ids = view.value.cards.map { it.card.trackId }.toSet()
        for (c in cards()) c.suggestedLink?.let { assertTrue(it in ids, "card ${c.trackId} links to missing $it") }
    }

    /** A lost Zaku at (.5,.8) and an unidentified card suggesting it; returns (zaku, new). */
    private fun GameSession.lostWithSuggestion(): Pair<Int, Int> {
        val zakuId = place(.5f, .8f)
        ok(Identify(zakuId, "U-1"))
        passGrace()
        val newId = place(.52f, .8f)
        assertEquals(zakuId, card(newId).suggestedLink)
        return zakuId to newId
    }

    @Test fun confirmRemovedClearsSuggestionsAndUndoRestoresThem() {
        val s = session()
        val (zakuId, newId) = s.lostWithSuggestion()
        s.ok(ConfirmRemoved(zakuId))
        assertNull(s.card(newId).suggestedLink)
        s.ok(Undo)
        assertEquals(TrackStatus.HIDDEN, s.card(zakuId).status)
        assertEquals(zakuId, s.card(newId).suggestedLink)
    }

    @Test fun linkLostClearsOtherSuggestionsForTheSameCard() {
        val s = session()
        val (zakuId, n1) = s.lostWithSuggestion()
        val n2 = s.place(.5f, .72f)
        assertEquals(zakuId, s.card(n2).suggestedLink)
        s.ok(LinkLost(n1, zakuId))
        assertNull(s.card(n2).suggestedLink)
        s.assertNoDanglingLinks()
    }

    @Test fun undoDoesNotResurrectUnidentifiedGhost() {
        val s = session()
        val (zakuId, newId) = s.lostWithSuggestion()
        s.ok(ConfirmRemoved(zakuId)) // N's suggestion is in the before-images
        s.passGrace()                // N, unidentified, is lost silently
        assertTrue(s.cards().none { it.trackId == newId })
        s.ok(Undo)
        assertEquals(TrackStatus.HIDDEN, s.card(zakuId).status)
        assertTrue(s.cards().none { it.trackId == newId }, "no unidentified HIDDEN ghost")
    }

    @Test fun unidentifiedLostOrHiddenCardsAreNotSuggested() {
        val s = session()
        s.putCard(TableCard(50, Side.A, .5f, .8f, status = TrackStatus.HIDDEN))
        s.putCard(TableCard(51, Side.A, .5f, .75f, status = TrackStatus.LOST))
        val n = s.place(.51f, .8f)
        assertNull(s.card(n).suggestedLink)
    }

    @Test fun newGameLeavesNoDanglingSuggestion() {
        val s = session()
        val (zakuId, newId) = s.lostWithSuggestion()
        s.ok(NewGame)
        assertTrue(s.cards().none { it.trackId == zakuId })
        assertNull(s.card(newId).suggestedLink)
    }

    @Test fun silentLossClearsSuggestionsPointingAtTheDeletedCard() {
        val s = session()
        val unknown = s.place(.2f, .8f)
        s.putCard(TableCard(99, Side.A, .8f, .8f, suggestedLink = unknown))
        s.passGrace()
        assertTrue(s.cards().none { it.trackId == unknown })
        assertNull(s.card(99).suggestedLink)
    }

    @Test fun setSetupLeavesNoDanglingSuggestion() {
        val s = session()
        val (zakuId, _) = s.lostWithSuggestion()
        val known = s.place(.2f, .8f)
        s.ok(Identify(known, "U-1"))
        val unknown = s.place(.8f, .8f)
        s.putCard(s.card(known).copy(suggestedLink = unknown))
        s.setSetup(setup2)
        s.assertNoDanglingLinks()
        assertNull(s.card(known).suggestedLink)
        assertNull(s.card(zakuId).suggestedLink)
    }

    @Test fun undoOfRemoveOnVisibleCardShowsItAgainWhileStillDetected() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.ok(Identify(id, "U-1"))
        s.ok(ConfirmRemoved(id))
        s.frame(det(.5f, .8f)) // the card never left the table
        s.ok(Undo)
        assertEquals(TrackStatus.HIDDEN, s.card(id).status, "undo alone restores it hidden")
        s.frame(det(.5f, .8f))
        val c = s.card(id)
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(zaku, c.card)
    }

    @Test fun hiddenOrLostCardOnALiveTrackBecomesVisibleAtItsTrackedPlace() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.ok(Identify(id, "U-1"))
        s.ok(ConfirmRemoved(id))
        s.slide(.5f, .6f, .8f, 90f) // moves and rests while it has no session card
        s.ok(Undo)
        assertEquals(TrackStatus.HIDDEN, s.card(id).status)
        s.frame(det(.6f, .8f, 90f))
        val c = s.card(id)
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(.6f, c.x, .011f)
        assertTrue(c.detectedRested)
        // A LOST status on a live track (no Lost event yet) is corrected too, prompt and suggestion gone.
        val other = s.place(.2f, .8f)
        s.putCard(s.card(id).copy(status = TrackStatus.LOST))
        s.putCard(s.card(other).copy(suggestedLink = id))
        s.frame(det(.6f, .8f, 90f), det(.2f, .8f))
        assertEquals(TrackStatus.VISIBLE, s.card(id).status)
        assertNull(s.card(other).suggestedLink)
    }

    @Test fun restoringCardIsNotTouchedByTheLiveTrackRule() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.putCard(s.card(id).copy(status = TrackStatus.RESTORING, card = zaku))
        s.frames(3, det(.5f, .8f))
        assertEquals(TrackStatus.RESTORING, s.card(id).status)
    }

    @Test fun lostTrackStaysHiddenAfterKeep() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.ok(Identify(id, "U-1"))
        s.passGrace()
        assertEquals(TrackStatus.LOST, s.card(id).status)
        s.ok(KeepHidden(id))
        s.frames(3)
        assertEquals(TrackStatus.HIDDEN, s.card(id).status)
    }

    // ---- F1: undo across re-setup ----

    @Test fun undoAfterResetupActsOnTheRelinkedCard() {
        val s = session()
        val old = s.place(.5f, .8f)
        s.ok(Identify(old, "U-1"))
        s.ok(Damage(old, 2))
        s.setSetup(setup2)
        val relinked = s.place(.5f, .8f)
        assertTrue(relinked != old)
        assertEquals(2, s.card(relinked).damage)
        s.ok(Undo) // "Zaku II −2 HP"
        val c = s.cards().single()
        assertEquals(relinked, c.trackId)
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(0, c.damage)
        assertEquals(zaku, c.card)
        s.ok(Undo) // "identified Zaku II"
        assertNull(s.cards().single().card)
    }

    @Test fun unchangedSetupIsANoOp() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.ok(Identify(id, "U-1"))
        val unknown = s.place(.2f, .8f)
        val v = s.view.value
        s.setSetup(setup.copy())
        assertEquals(v, s.view.value)
        s.frames(3, det(.5f, .8f), det(.2f, .8f))
        assertEquals(TrackStatus.VISIBLE, s.card(id).status)
        assertEquals(setOf(id, unknown), s.cards().map { it.trackId }.toSet())
    }

    @Test fun undoingALinkThenEarlierEditsLeavesNoDuplicate() {
        val s = session()
        val zakuId = s.place(.5f, .8f)
        s.ok(Identify(zakuId, "U-1"))
        s.ok(Damage(zakuId, 2))
        s.passGrace()
        val newId = s.place(.52f, .8f)
        s.ok(LinkLost(newId, zakuId))
        s.ok(Undo) // the link
        s.ok(Undo) // the damage
        val zakus = s.cards().filter { it.card != null }
        assertEquals(listOf(zakuId), zakus.map { it.trackId })
        assertEquals(0, zakus.single().damage)
        assertNull(s.card(newId).card)
    }

    // ---- F2: re-attaching RESTORING neighbours ----

    /**
     * Two identified neighbours .0736 table-height units apart (left: damage 1, right: damage 2),
     * re-setup, then both seen again shifted right by [dx] (normalized x). Returns the new cards.
     */
    private fun resetupNeighbours(dx: Float, rightFirst: Boolean): List<TableCard> {
        now = 0L
        val s = session()
        s.frames(3, det(.40f, .8f), det(.446f, .8f))
        val (l, r) = s.cards().sortedBy { it.x }.map { it.trackId }
        s.ok(Identify(l, "U-1")); s.ok(Damage(l, 1))
        s.ok(Identify(r, "U-1")); s.ok(Damage(r, 2))
        s.setSetup(setup2)
        val dets = listOf(det(.40f + dx, .8f), det(.446f + dx, .8f)).let { if (rightFirst) it.reversed() else it }
        s.frames(3, *dets.toTypedArray())
        s.assertNoDanglingLinks()
        return s.cards().filter { it.trackId != l && it.trackId != r }.sortedBy { it.x }
    }

    @Test fun ambiguousRestoringNeighboursAreNeverSwapped() {
        for (rightFirst in listOf(false, true)) {
            val (left, right) = resetupNeighbours(.028f, rightFirst)
            assertTrue(left.card == null || left.damage == 1, "left got the right card's stats: $left")
            assertTrue(right.card == null || right.damage == 2, "right got the left card's stats: $right")
            for (c in listOf(left, right)) if (c.card == null) assertTrue(c.suggestedLink != null, "unlinked card must get a suggestion: $c")
        }
    }

    @Test fun clearRestoringNeighboursStillLinkAutomatically() {
        for (dx in listOf(0f, .01f, .015f)) for (rightFirst in listOf(false, true)) {
            val (left, right) = resetupNeighbours(dx, rightFirst)
            assertEquals(1, left.damage, "dx $dx: $left")
            assertEquals(2, right.damage, "dx $dx: $right")
        }
    }

    // ---- F3: within-grace relink ----

    @Test fun cardPutBackNearbyWithinGraceKeepsItsStatsSilently() {
        val s = session()
        val id = s.place(.5f, .8f)
        s.ok(Identify(id, "U-1"))
        s.ok(Damage(id, 1))
        s.frames(10)                   // lifted for 1 s
        s.frames(3, det(.5f, .74f))    // put back .06 away
        val c = s.cards().single()
        assertEquals(id, c.trackId)
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(1, c.damage)
        assertEquals(.74f, c.y, 1e-3f)
        s.frames(40, det(.5f, .74f))
        assertEquals(TrackStatus.VISIBLE, s.card(id).status)
        assertEquals(2, s.view.value.log.size)
    }

    // ---- F4: undo brings prompts back ----

    @Test fun undoOfStillHereMakesTheCardLostAgain() {
        val s = session()
        val (zakuId, newId) = s.lostWithSuggestion()
        s.ok(KeepHidden(zakuId))
        assertEquals(TrackStatus.HIDDEN, s.card(zakuId).status)
        s.ok(Undo)
        assertEquals(TrackStatus.LOST, s.card(zakuId).status)
        assertEquals(zakuId, s.card(newId).suggestedLink)
        s.frames(3, det(.52f, .8f))
        assertEquals(TrackStatus.LOST, s.card(zakuId).status)
    }

    @Test fun undoOfLinkBringsTheLostCardBackLost() {
        val s = session()
        val (zakuId, newId) = s.lostWithSuggestion()
        s.ok(LinkLost(newId, zakuId))
        s.ok(Undo)
        assertEquals(TrackStatus.LOST, s.card(zakuId).status)
        assertEquals(zaku, s.card(zakuId).card)
        assertNull(s.card(newId).card)
        assertEquals(zakuId, s.card(newId).suggestedLink)
        s.frames(3, det(.52f, .8f))
        assertEquals(TrackStatus.LOST, s.card(zakuId).status)
    }

    @Test fun undoOfLinkOfAHiddenCardBringsItBackHidden() {
        val s = session()
        val (zakuId, newId) = s.lostWithSuggestion()
        s.ok(KeepHidden(zakuId))
        s.ok(LinkLost(newId, zakuId))
        s.ok(Undo)
        assertEquals(TrackStatus.HIDDEN, s.card(zakuId).status)
    }

    // ---- safe within-grace hand-over ----

    private fun newCardNearRemovedOrIgnored(drop: (Int) -> Command) {
        val s = session()
        val id = s.place(.5f, .8f)
        s.ok(Identify(id, "U-1"))
        s.ok(drop(id))             // while it is still in view
        s.frames(2, det(.5f, .8f))
        s.frames(10)               // lifted for 1 s
        s.frames(3, det(.5f, .74f)) // a new card put down .06 away
        val c = s.cards().single()
        assertTrue(c.trackId != id, "$c")
        assertNull(c.card)
        assertEquals(TrackStatus.VISIBLE, c.status)
        assertEquals(.74f, c.y, 1e-3f)
    }

    @Test fun newCardNearARemovedCardShowsAsUnknown() = newCardNearRemovedOrIgnored { ConfirmRemoved(it) }

    @Test fun newCardNearAnIgnoredCardShowsAsUnknown() = newCardNearRemovedOrIgnored { Ignore(it) }

    @Test fun cardSeenSinceTheLossKeepsTheSuggestionAndTheStatsStayPut() {
        val s = session()
        val a = s.place(.5f, .8f)
        s.ok(Identify(a, "U-1"))
        s.ok(Damage(a, 1))
        val back = s.place(.5f, .74f)       // put back within 100 ms: a "?" card
        s.frames(10, det(.5f, .74f))
        s.frames(3, det(.5f, .74f), det(.5f, .87f)) // ~1 s later another card lands at .87
        val other = s.cards().single { it.trackId != a && it.trackId != back }
        assertNull(other.card, "A's stats must not move to the .87 card: $other")
        assertEquals(1, s.card(a).damage)
        s.frames(30, det(.5f, .74f), det(.5f, .87f))
        assertEquals(TrackStatus.LOST, s.card(a).status)
        assertEquals(a, s.card(back).suggestedLink)
        assertNull(s.card(other.trackId).suggestedLink)
    }
}
