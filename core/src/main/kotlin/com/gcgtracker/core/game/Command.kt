package com.gcgtracker.core.game

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface Command {
    @Serializable @SerialName("identify")
    data class Identify(val trackId: Int, val cardId: String) : Command

    @Serializable @SerialName("custom")
    data class IdentifyCustom(
        val trackId: Int, val name: String, val ap: Int, val hp: Int, val isBase: Boolean,
    ) : Command

    @Serializable @SerialName("damage")
    data class Damage(val trackId: Int, val delta: Int) : Command

    @Serializable @SerialName("pilot")
    data class SetPilot(val trackId: Int, val cardId: String?) : Command

    @Serializable @SerialName("buff")
    data class AddBuff(val trackId: Int, val ap: Int, val hp: Int, val permanent: Boolean) : Command

    @Serializable @SerialName("rested")
    data class SetRested(val trackId: Int, val rested: Boolean?) : Command

    @Serializable @SerialName("ignore")
    data class Ignore(val trackId: Int) : Command

    @Serializable @SerialName("removed")
    data class ConfirmRemoved(val trackId: Int) : Command

    @Serializable @SerialName("keep")
    data class KeepHidden(val trackId: Int) : Command

    @Serializable @SerialName("link")
    data class LinkLost(val newTrackId: Int, val lostTrackId: Int) : Command

    /**
     * Ends the current turn. With [expectedTurn] set (the turn the sender's screen showed) it fails
     * if that turn has already ended, so two players tapping at once do not skip a turn.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable @SerialName("endTurn")
    data class EndTurn(@EncodeDefault(EncodeDefault.Mode.NEVER) val expectedTurn: Side? = null) : Command

    @Serializable @SerialName("undo")
    data object Undo : Command

    @Serializable @SerialName("newGame")
    data object NewGame : Command

    @Serializable @SerialName("renameSide")
    data class RenameSide(val side: Side, val name: String) : Command
}
