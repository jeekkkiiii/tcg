package com.gcgtracker.core.game

import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.track.TableView
import kotlinx.serialization.Serializable

@Serializable
enum class Side { A, B }

@Serializable
data class Buff(val ap: Int = 0, val hp: Int = 0)

@Serializable
enum class TrackStatus { VISIBLE, LOST, HIDDEN, RESTORING }

/** x and y are normalized 0..1 table coordinates; y = 1 is the tablet's edge. */
@Serializable
data class TableCard(
    val trackId: Int,
    val side: Side,
    val x: Float,
    val y: Float,
    val status: TrackStatus = TrackStatus.VISIBLE,
    val detectedRested: Boolean = false,
    val restedOverride: Boolean? = null,
    val ignored: Boolean = false,
    val card: CardDef? = null,
    val pilot: CardDef? = null,
    val damage: Int = 0,
    val turnBuff: Buff = Buff(),
    val permBuff: Buff = Buff(),
    val suggestedLink: Int? = null,
) {
    val rested: Boolean
        get() = !(card?.kind?.isBase ?: false) && (restedOverride ?: detectedRested)

    fun withStatsFrom(o: TableCard) = copy(
        card = o.card, pilot = o.pilot, damage = o.damage, turnBuff = o.turnBuff,
        permBuff = o.permBuff, restedOverride = o.restedOverride, ignored = o.ignored,
    )
}

@Serializable
data class LogEntry(val seq: Long, val atMs: Long, val who: String, val text: String)

@Serializable
data class CardView(val card: TableCard, val stats: DerivedStats?)

@Serializable
data class GameView(
    val version: Long,
    val sideNames: Map<Side, String>,
    val turn: Side,
    val turnNumber: Int,
    val cards: List<CardView>,
    val log: List<LogEntry>,
    val canUndo: Boolean,
    /** Where the tablet stands (from the current setup); phones order cards by it. */
    val tableView: TableView = TableView.PLAYER_SIDE,
)
