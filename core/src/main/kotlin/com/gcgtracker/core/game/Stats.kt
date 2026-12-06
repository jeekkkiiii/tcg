package com.gcgtracker.core.game

import kotlinx.serialization.Serializable
import kotlin.math.sign

/** Trends are -1/0/+1 against the printed base value. */
@Serializable
data class DerivedStats(
    val ap: Int,
    val maxHp: Int,
    val hp: Int,
    val apTrend: Int,
    val hpTrend: Int,
    val destroyed: Boolean,
)

object Stats {
    fun of(c: TableCard): DerivedStats? {
        val card = c.card ?: return null
        val ap = maxOf(
            0,
            card.ap + (c.pilot?.ap ?: 0) + c.permBuff.ap + c.turnBuff.ap,
        )
        val maxHp = card.hp + (c.pilot?.hp ?: 0) + c.permBuff.hp + c.turnBuff.hp
        val hp = maxHp - c.damage
        return DerivedStats(
            ap = ap,
            maxHp = maxHp,
            hp = hp,
            apTrend = (ap - card.ap).sign,
            hpTrend = (maxHp - card.hp).sign,
            destroyed = hp <= 0,
        )
    }
}
