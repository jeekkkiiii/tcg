package com.gcgtracker.core.cards

import kotlinx.serialization.Serializable

@Serializable
enum class CardKind {
    UNIT, PILOT, COMMAND_PILOT, BASE, EX_BASE, TOKEN_UNIT;

    val isBase get() = this == BASE || this == EX_BASE
    val isPilot get() = this == PILOT || this == COMMAND_PILOT
}

@Serializable
data class CardDef(
    val id: String,
    val name: String,
    val kind: CardKind,
    val ap: Int,
    val hp: Int,
    val set: String,
    val pilotName: String? = null,
)

object CardKinds {
    val TABLE = setOf(CardKind.UNIT, CardKind.BASE, CardKind.EX_BASE, CardKind.TOKEN_UNIT)
    val PILOTS = setOf(CardKind.PILOT, CardKind.COMMAND_PILOT)
}
