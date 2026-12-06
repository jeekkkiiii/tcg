package com.gcgtracker.core.game

import kotlinx.serialization.json.Json

object GameJson {
    val json: Json = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
}
