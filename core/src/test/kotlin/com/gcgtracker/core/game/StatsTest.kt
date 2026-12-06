package com.gcgtracker.core.game

import com.gcgtracker.core.cards.CardDef
import com.gcgtracker.core.cards.CardKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun unit(ap: Int, hp: Int) =
    TableCard(1, Side.A, .5f, .5f, card = CardDef("U-1", "Zaku II", CardKind.UNIT, ap, hp, "ST01"))

internal fun pilot(ap: Int, hp: Int) = CardDef("P-1", "Amuro Ray", CardKind.PILOT, ap, hp, "ST01")

class StatsTest {
    @Test fun pilotAndBuffsAdd() {
        val s = Stats.of(unit(ap = 3, hp = 4).copy(pilot = pilot(2, 1), permBuff = Buff(1, 0), turnBuff = Buff(0, 2), damage = 3))!!
        assertEquals(DerivedStats(ap = 6, maxHp = 7, hp = 4, apTrend = 1, hpTrend = 1, destroyed = false), s)
    }

    @Test fun apFlooredAtZero() = assertEquals(0, Stats.of(unit(ap = 1, hp = 3).copy(turnBuff = Buff(-3, 0)))!!.ap)

    @Test fun destroyedAtZeroOrBelow() = assertTrue(Stats.of(unit(ap = 1, hp = 3).copy(damage = 4))!!.destroyed)

    @Test fun destroyedExactlyAtZero() = assertTrue(Stats.of(unit(ap = 1, hp = 3).copy(damage = 3))!!.destroyed)

    @Test fun downTrends() {
        val s = Stats.of(unit(ap = 3, hp = 4).copy(turnBuff = Buff(-1, -1)))!!
        assertEquals(-1, s.apTrend)
        assertEquals(-1, s.hpTrend)
    }

    @Test fun unidentifiedHasNoStats() = assertNull(Stats.of(TableCard(1, Side.A, .5f, .5f)))

    @Test fun baseIsNeverRested() {
        val base = TableCard(1, Side.A, .5f, .5f, detectedRested = true,
            card = CardDef("B-1", "Base", CardKind.BASE, 0, 5, "ST01"))
        assertEquals(false, base.rested)
        assertEquals(true, unit(1, 1).copy(detectedRested = true).rested)
        assertEquals(false, unit(1, 1).copy(detectedRested = true, restedOverride = false).rested)
    }
}
