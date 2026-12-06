package com.gcgtracker.app.setup

import com.gcgtracker.core.game.GameJson
import com.gcgtracker.core.track.TableSetup
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Width × height of the upright analysis frames, in pixels. */
data class ImageSize(val width: Int, val height: Int)

/**
 * A table setup plus the analysis image size its corners were tapped in. [imageSize] is null
 * for setups saved by earlier builds, which did not record it.
 */
data class SavedSetup(val setup: TableSetup, val imageSize: ImageSize?)

/**
 * JSON form of [SavedSetup]: `{"setup": <TableSetup>, "imageWidth": w, "imageHeight": h}`. A plain
 * TableSetup object (earlier builds) decodes with no size. [decode] throws on invalid content.
 */
object SetupCodec {
    private val json = GameJson.json

    fun encode(s: SavedSetup): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("setup", json.encodeToJsonElement(TableSetup.serializer(), s.setup))
            s.imageSize?.let {
                put("imageWidth", it.width)
                put("imageHeight", it.height)
            }
        },
    )

    fun decode(text: String): SavedSetup {
        val obj = json.parseToJsonElement(text).jsonObject
        val saved = if ("setup" in obj) {
            val setup = json.decodeFromJsonElement(TableSetup.serializer(), obj.getValue("setup"))
            val w = obj["imageWidth"]?.jsonPrimitive?.int
            val h = obj["imageHeight"]?.jsonPrimitive?.int
            SavedSetup(setup, if (w != null && h != null) ImageSize(w, h) else null)
        } else {
            SavedSetup(json.decodeFromJsonElement(TableSetup.serializer(), obj), null)
        }
        validate(saved)
        return saved
    }

    private fun validate(saved: SavedSetup) {
        val s = saved.setup
        require(s.corners.size == 4) { "need 4 corners" }
        require(s.corners.all { it.x.isFinite() && it.y.isFinite() }) { "corner not finite" }
        require(s.tableAspect.isFinite() && s.tableAspect > 0f) { "bad aspect ${s.tableAspect}" }
        for (z in listOf(s.zoneA, s.zoneB)) require(z.left < z.right && z.top < z.bottom) { "empty zone $z" }
        saved.imageSize?.let { require(it.width > 0 && it.height > 0) { "bad image size $it" } }
    }
}
