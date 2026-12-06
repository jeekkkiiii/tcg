package com.gcgtracker.app.table

import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.cards.CardKind
import com.gcgtracker.core.game.Buff
import com.gcgtracker.core.game.CardView
import com.gcgtracker.core.game.Side
import com.gcgtracker.core.game.Stats
import com.gcgtracker.core.game.TableCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChipTextTest {
    private val unit = CardDef("GD01-001", "Gundam", CardKind.UNIT, ap = 3, hp = 4, set = "GD01")
    private val base = CardDef("GD01-120", "White Base", CardKind.BASE, ap = 0, hp = 3, set = "GD01")
    private val pilot = CardDef("GD01-090", "Amuro Ray", CardKind.PILOT, ap = 1, hp = 1, set = "GD01")

    private fun view(c: TableCard) = CardView(c, Stats.of(c))
    private fun table(card: CardDef?) = TableCard(1, Side.A, 0.5f, 0.5f, card = card)

    @Test
    fun unitShowsApAndHpOverMax() {
        val chip = ChipText.of(view(table(unit).copy(pilot = pilot, damage = 2)))
        assertEquals("AP 4 · HP 3/5", chip.text)
        assertEquals(listOf("AP 4" to Tone.UP, " · " to Tone.PLAIN, "HP 3/5" to Tone.UP), chip.parts.map { it.text to it.tone })
        assertTrue(chip.damaged)
        assertFalse(chip.rested)
        assertFalse(chip.destroyed)
        assertFalse(chip.unidentified)
    }

    @Test
    fun trendsColourEachStatSeparately() {
        val chip = ChipText.of(view(table(unit).copy(turnBuff = Buff(ap = -1), permBuff = Buff(hp = 0))))
        assertEquals("AP 2 · HP 4/4", chip.text)
        assertEquals(Tone.DOWN, chip.apTone)
        assertEquals(Tone.PLAIN, chip.hpTone)
        val up = ChipText.of(view(table(unit).copy(permBuff = Buff(hp = 2))))
        assertEquals(Tone.PLAIN, up.apTone)
        assertEquals(Tone.UP, up.hpTone)
        assertFalse(up.damaged)
    }

    @Test
    fun baseShowsHpOnly() {
        val chip = ChipText.of(view(table(base)))
        assertEquals("HP 3/3", chip.text)
        assertNull(chip.parts.firstOrNull { it.text.startsWith("AP") })
        // Bases never rest, even if the detector thinks so.
        assertFalse(ChipText.of(view(table(base).copy(detectedRested = true))).rested)
    }

    @Test
    fun unidentifiedIsAQuestionMark() {
        val chip = ChipText.of(view(table(null)))
        assertEquals("?", chip.text)
        assertTrue(chip.unidentified)
        assertFalse(chip.damaged)
        assertFalse(chip.destroyed)
        assertFalse(chip.rested)
    }

    @Test
    fun destroyedWhenHpReachesZero() {
        val chip = ChipText.of(view(table(unit).copy(damage = 4)))
        assertEquals("AP 3 · HP 0/4", chip.text)
        assertTrue(chip.destroyed)
        assertEquals("Destroyed?", chip.warning)
        assertNull(ChipText.of(view(table(unit))).warning)
    }

    @Test
    fun restedAddsTheRestedMark() {
        val detected = ChipText.of(view(table(unit).copy(detectedRested = true)))
        assertTrue(detected.rested)
        assertEquals("AP 3 · HP 4/4 ⟲", detected.text)
        // A manual override wins over the detector.
        assertFalse(ChipText.of(view(table(unit).copy(detectedRested = true, restedOverride = false))).rested)
        assertTrue(ChipText.of(view(table(unit).copy(restedOverride = true))).rested)
    }
}
