package com.gcgtracker.app.setup

import android.content.Context
import android.util.Log
import com.gcgtracker.app.persist.JsonFileStore
import java.io.File

/**
 * The table setup in `filesDir/setup.json`, with the analysis image size its corners were tapped
 * in. Corners are in analysis-image pixels (the upright RGBA frame after CameraX applied the
 * rotation). A corrupt or invalid file loads as null.
 */
class SetupStore(ctx: Context) {
    private val store = JsonFileStore(
        file = File(ctx.filesDir, "setup.json"),
        encode = SetupCodec::encode,
        decode = SetupCodec::decode,
        warn = { msg, e -> Log.w(TAG, msg, e) },
    )

    fun load(): SavedSetup? = store.load()

    fun save(s: SavedSetup) = store.save(s)

    private companion object {
        const val TAG = "SetupStore"
    }
}
