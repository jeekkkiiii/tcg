package com.gcgtracker.core.track

import com.gcgtracker.core.game.GameJson
import kotlin.test.Test
import kotlin.test.assertEquals

class TableSetupJsonTest {
    private val json = GameJson.json

    @Test fun missingViewDefaultsToPlayerSide() {
        // A setup as saved by the current release, before the view setting existed.
        val old = """
            {"corners":[{"x":0.0,"y":0.0},{"x":1000.0,"y":0.0},{"x":1000.0,"y":700.0},{"x":0.0,"y":700.0}],
             "zoneA":{"left":0.0,"top":0.55,"right":1.0,"bottom":1.0},
             "zoneB":{"left":0.0,"top":0.0,"right":1.0,"bottom":0.45},
             "tableAspect":1.6}
        """.trimIndent()
        val s = json.decodeFromString(TableSetup.serializer(), old)
        assertEquals(TableView.PLAYER_SIDE, s.view)
        assertEquals(testSetup, s)
    }

    @Test fun tableEndRoundTrips() {
        val s = testSetup.copy(view = TableView.TABLE_END)
        val text = json.encodeToString(TableSetup.serializer(), s)
        assertEquals(s, json.decodeFromString(TableSetup.serializer(), text))
    }
}
