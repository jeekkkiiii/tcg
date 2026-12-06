package com.gcgtracker.app.setup

import android.content.Context
import android.util.Log
import com.gcgtracker.app.persist.JsonFileStore
import com.gcgtracker.core.game.GameJson
import com.gcgtracker.core.track.TableSetup
import java.io.File

/**
 * The table setup in `filesDir/setup.json`. Corners are in analysis-image pixels (the upright
 * RGBA frame after CameraX applied the rotation). A corrupt or invalid file loads as null.
 */
class SetupStore(ctx: Context) {
    private val store = JsonFileStore(
        file = File(ctx.filesDir, "setup.json"),
        encode = { s: TableSetup -> GameJson.json.encodeToString(TableSetup.serializer(), s) },
        decode = { text -> GameJson.json.decodeFromString(TableSetup.serializer(), text).also(::validate) },
        warn = { msg, e -> Log.w(TAG, msg, e) },
    )

    fun load(): TableSetup? = store.load()

    fun save(s: TableSetup) = store.save(s)

    private fun validate(s: TableSetup) {
        require(s.corners.size == 4) { "need 4 corners" }
        require(s.corners.all { it.x.isFinite() && it.y.isFinite() }) { "corner not finite" }
        require(s.tableAspect.isFinite() && s.tableAspect > 0f) { "bad aspect ${s.tableAspect}" }
        for (z in listOf(s.zoneA, s.zoneB)) require(z.left < z.right && z.top < z.bottom) { "empty zone $z" }
    }

    private companion object {
        const val TAG = "SetupStore"
    }
}
