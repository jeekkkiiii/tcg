package com.gcgtracker.server

import com.gcgtracker.core.game.Command
import com.gcgtracker.core.game.GameJson
import com.gcgtracker.core.game.GameView
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Same Json as the game core (classDiscriminator "type", ignoreUnknownKeys, encodeDefaults). */
val ProtocolJson = GameJson.json

@Serializable
sealed interface ClientMessage {
    @Serializable @SerialName("hello")
    data class Hello(val name: String) : ClientMessage

    @Serializable @SerialName("command")
    data class Cmd(val command: Command) : ClientMessage
}

@Serializable
sealed interface ServerMessage {
    @Serializable @SerialName("state")
    data class State(val state: GameView) : ServerMessage

    @Serializable @SerialName("error")
    data class Error(val message: String) : ServerMessage
}
