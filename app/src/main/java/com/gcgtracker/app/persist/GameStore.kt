package com.gcgtracker.app.persist

import android.content.Context
import android.util.Log
import com.gcgtracker.core.persist.SavedGame
import com.gcgtracker.core.persist.SavedGameJson
import java.io.File

/** The current game in `filesDir/game.json`. A corrupt file loads as null (a fresh game). */
class GameStore(ctx: Context) {
    private val store = JsonFileStore(
        file = File(ctx.filesDir, "game.json"),
        encode = SavedGameJson::encode,
        decode = SavedGameJson::decode,
        warn = { msg, e -> Log.w(TAG, msg, e) },
    )

    fun load(): SavedGame? = store.load()

    fun save(g: SavedGame) = store.save(g)

    private companion object {
        const val TAG = "GameStore"
    }
}
