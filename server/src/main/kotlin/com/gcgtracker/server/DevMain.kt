package com.gcgtracker.server

import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.cards.CardKind
import com.gcgtracker.core.cards.CardKinds
import com.gcgtracker.core.game.Command
import com.gcgtracker.core.game.GameSession
import com.gcgtracker.core.game.Side
import com.gcgtracker.core.game.TableCard
import com.gcgtracker.core.game.TrackStatus
import com.gcgtracker.core.track.Pt
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.core.track.TableView
import com.gcgtracker.core.track.ZoneRect

fun main() {
    val db = CardDb.loadBundled()
    fun find(q: String, kinds: Set<CardKind> = CardKinds.TABLE) =
        db.search(q, kinds, 20).firstOrNull() ?: error("card not found: $q")
    val gundam = find("gundam", setOf(CardKind.UNIT))
    val amuro = find("amuro ray", CardKinds.PILOTS)
    val exBase = find("ex base", setOf(CardKind.EX_BASE))
    val zaku = find("zaku ii", setOf(CardKind.UNIT))
    val char = find("char's zaku ii", setOf(CardKind.UNIT))

    val session = GameSession(db)
    if (System.getenv("GCG_VIEW") == "TABLE_END") {
        // Set up first: a new setup turns identified cards into RESTORING, so the cards come after.
        session.setSetup(
            TableSetup(
                corners = listOf(Pt(0f, 0f), Pt(1000f, 0f), Pt(1000f, 700f), Pt(0f, 700f)),
                zoneA = ZoneRect(0.03f, 0.03f, 0.47f, 0.97f),
                zoneB = ZoneRect(0.53f, 0.03f, 0.97f, 0.97f),
                tableAspect = 1.4f,
                view = TableView.TABLE_END,
            ),
        )
        // Side A on the left, Side B on the right, distinct y so the per-seat order is visible.
        session.putCard(TableCard(1, Side.A, 0.2f, 0.3f, card = gundam))
        session.putCard(TableCard(2, Side.A, 0.2f, 0.5f, card = exBase))
        session.putCard(TableCard(3, Side.A, 0.2f, 0.7f, card = zaku))
        session.putCard(TableCard(4, Side.B, 0.8f, 0.3f, card = zaku))
        session.putCard(TableCard(5, Side.B, 0.8f, 0.5f, card = char))
        session.putCard(TableCard(6, Side.B, 0.8f, 0.7f, card = exBase))
        startServer(session, db)
        return
    }
    session.putCard(TableCard(1, Side.A, 0.25f, 0.8f, card = gundam))
    session.putCard(TableCard(2, Side.A, 0.50f, 0.8f, card = exBase))
    session.putCard(TableCard(3, Side.A, 0.75f, 0.8f))
    session.putCard(TableCard(4, Side.B, 0.20f, 0.2f, card = zaku, detectedRested = true))
    session.putCard(TableCard(5, Side.B, 0.40f, 0.2f, card = char))
    session.putCard(TableCard(6, Side.B, 0.60f, 0.2f, card = exBase))
    session.putCard(TableCard(7, Side.B, 0.80f, 0.2f, status = TrackStatus.LOST, card = zaku))
    // An unidentified card seen where the lost Zaku was: its prompt offers "It's this card".
    session.putCard(TableCard(8, Side.B, 0.82f, 0.25f, suggestedLink = 7))
    // A lost Gundam with two unidentified cards near it: no single "It's this card" to offer.
    session.putCard(TableCard(9, Side.A, 0.90f, 0.85f, status = TrackStatus.LOST, card = gundam))
    session.putCard(TableCard(10, Side.A, 0.88f, 0.80f, suggestedLink = 9))
    session.putCard(TableCard(11, Side.A, 0.92f, 0.80f, suggestedLink = 9))
    session.apply(Command.Damage(1, 1), "Demo")
    session.apply(Command.SetPilot(1, amuro.id), "Demo")
    session.apply(Command.AddBuff(5, 1, 0, permanent = false), "Demo")

    startServer(session, db)
}

private fun startServer(session: GameSession, db: CardDb) {
    val port = TableServer(session, db, System.getenv("PORT")?.toIntOrNull() ?: 8080).start()
    println("GCG Table Tracker running at http://localhost:$port/")
    Thread.currentThread().join()
}
