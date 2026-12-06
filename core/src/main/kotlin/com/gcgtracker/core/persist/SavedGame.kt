package com.gcgtracker.core.persist

import com.gcgtracker.core.game.GameJson
import com.gcgtracker.core.game.LogEntry
import com.gcgtracker.core.game.Side
import com.gcgtracker.core.game.TableCard
import kotlinx.serialization.Serializable

/** Persisted game state: only identified, non-ignored cards are kept. */
@Serializable
data class SavedGame(
    val sideNames: Map<Side, String>,
    val turn: Side,
    val turnNumber: Int,
    val cards: List<TableCard>,
    val log: List<LogEntry>,
)

object SavedGameJson {
    fun encode(s: SavedGame): String = GameJson.json.encodeToString(SavedGame.serializer(), s)
    fun decode(s: String): SavedGame = GameJson.json.decodeFromString(SavedGame.serializer(), s)
}
