package com.gcgtracker.app.table

import com.gcgtracker.core.game.CardView
import com.gcgtracker.core.game.DerivedStats

/** How a stat compares with the printed card: drawn green (UP), red (DOWN) or plain. */
enum class Tone { PLAIN, UP, DOWN }

data class ChipPart(val text: String, val tone: Tone)

/**
 * What a card's overlay chip shows. [parts] in order make up [text] (e.g. `AP 4 · HP 3/5`,
 * `HP 3/3` for bases, `?` when unidentified, with ` ⟲` appended when rested).
 */
data class ChipLabel(
    val parts: List<ChipPart>,
    val apTone: Tone,
    val hpTone: Tone,
    /** Shown as a damage dot. */
    val damaged: Boolean,
    val rested: Boolean,
    /** Shown as a red outline with [warning]. */
    val destroyed: Boolean,
    val unidentified: Boolean,
) {
    val text: String get() = parts.joinToString("") { it.text }
    val warning: String? get() = if (destroyed) DESTROYED else null

    companion object {
        const val DESTROYED = "Destroyed?"
    }
}

/** Builds overlay chip labels; mirrors the phone page (bases show HP only, never rest). */
object ChipText {
    const val RESTED_MARK = "⟲"
    private const val SEP = " · "

    fun of(cv: CardView): ChipLabel {
        val c = cv.card
        val def = c.card
        val stats: DerivedStats? = cv.stats
        if (def == null || stats == null) {
            return ChipLabel(
                parts = listOf(ChipPart("?", Tone.PLAIN)),
                apTone = Tone.PLAIN, hpTone = Tone.PLAIN,
                damaged = false, rested = false, destroyed = false, unidentified = true,
            )
        }
        val isBase = def.kind.isBase
        val apTone = tone(stats.apTrend)
        val hpTone = tone(stats.hpTrend)
        val rested = c.rested // already false for bases
        val parts = buildList {
            if (!isBase) {
                add(ChipPart("AP ${stats.ap}", apTone))
                add(ChipPart(SEP, Tone.PLAIN))
            }
            add(ChipPart("HP ${stats.hp}/${stats.maxHp}", hpTone))
            if (rested) add(ChipPart(" $RESTED_MARK", Tone.PLAIN))
        }
        return ChipLabel(
            parts = parts,
            apTone = if (isBase) Tone.PLAIN else apTone,
            hpTone = hpTone,
            damaged = c.damage > 0,
            rested = rested,
            destroyed = stats.destroyed,
            unidentified = false,
        )
    }

    private fun tone(trend: Int) = when {
        trend > 0 -> Tone.UP
        trend < 0 -> Tone.DOWN
        else -> Tone.PLAIN
    }
}
