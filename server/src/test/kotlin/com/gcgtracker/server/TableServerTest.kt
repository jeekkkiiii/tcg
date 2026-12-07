package com.gcgtracker.server

import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.game.Command
import com.gcgtracker.core.game.GameSession
import com.gcgtracker.core.game.Side
import com.gcgtracker.core.game.TableCard
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TableServerTest {
    private val db = CardDb.loadBundled()
    private val gundam = db.search("gundam", com.gcgtracker.core.cards.CardKinds.TABLE).first { it.kind == com.gcgtracker.core.cards.CardKind.UNIT }

    private fun newSession() = GameSession(db).also {
        it.putCard(TableCard(1, Side.A, 0.5f, 0.8f, card = gundam))
    }

    private fun ApplicationTestBuilder.setup(session: GameSession, snapshot: () -> DebugSnapshot? = { null }) {
        application { tableModule(session, db, snapshot) }
    }

    private val snap = DebugSnapshot(byteArrayOf(-119, 80, 78, 71, 1, 2, 3), """{"setup":{}}""", 1_700_000_000_000L)

    private fun frame(m: ClientMessage) = Frame.Text(ProtocolJson.encodeToString(ClientMessage.serializer(), m))

    private suspend fun DefaultClientWebSocketSession.next(): ServerMessage =
        ProtocolJson.decodeFromString(ServerMessage.serializer(), (incoming.receive() as Frame.Text).readText())

    @Test fun servesPhonePage() = testApplication {
        setup(newSession())
        val r = client.get("/")
        assertEquals(HttpStatusCode.OK, r.status)
        assertTrue(r.bodyAsText().contains("<title>GCG Table Tracker</title>"))
    }

    @Test fun snapshotMissingIs404() = testApplication {
        setup(newSession())
        assertEquals(HttpStatusCode.NotFound, client.get("/debug/snapshot.png").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/debug/setup.json").status)
    }

    @Test fun snapshotServedWhenPresent() = testApplication {
        setup(newSession()) { snap }
        val png = client.get("/debug/snapshot.png")
        assertEquals(HttpStatusCode.OK, png.status)
        assertEquals("image/png", png.headers["Content-Type"])
        assertEquals("no-store", png.headers["Cache-Control"])
        assertTrue(png.readRawBytes().contentEquals(snap.png))
        val json = client.get("/debug/setup.json")
        assertEquals(HttpStatusCode.OK, json.status)
        assertTrue(json.headers["Content-Type"]!!.startsWith("application/json"))
        assertEquals(snap.setupJson, json.bodyAsText())
    }

    @Test fun debugPageListsLinks() = testApplication {
        setup(newSession()) { snap }
        val page = client.get("/debug").bodyAsText()
        assertTrue(page.contains("/debug/snapshot.png") && page.contains("/debug/setup.json"))
        val none = testNone()
        assertTrue(none.contains("No snapshot yet"))
        assertTrue(!none.contains("/debug/snapshot.png"))
    }

    private suspend fun testNone(): String {
        var body = ""
        testApplication {
            setup(newSession())
            body = client.get("/debug").bodyAsText()
        }
        return body
    }

    @Test fun cardSearch() = testApplication {
        setup(newSession())
        val r = client.get("/api/cards?q=gundam")
        assertEquals(HttpStatusCode.OK, r.status)
        val list = ProtocolJson.decodeFromString<List<com.gcgtracker.core.cards.CardDef>>(r.bodyAsText())
        assertTrue(list.isNotEmpty() && list.size <= 20)
        assertTrue(list.first().name.contains("Gundam", ignoreCase = true))
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/cards?q=a&kinds=NOPE").status)
        assertEquals("[]", client.get("/api/cards").bodyAsText())
    }

    @Test fun stateEndpoint() = testApplication {
        setup(newSession())
        val v = ProtocolJson.decodeFromString<com.gcgtracker.core.game.GameView>(client.get("/api/state").bodyAsText())
        assertEquals(1, v.cards.size)
    }

    @Test fun wsSendsStateOnConnect() = testApplication {
        setup(newSession())
        val c = createClient { install(WebSockets) }
        c.webSocket("/ws") { assertIs<ServerMessage.State>(next()) }
    }

    @Test fun wsCommandAppliesAndBroadcasts() = testApplication {
        setup(newSession())
        val c = createClient { install(WebSockets) }
        val c1 = c
        withTimeout(10_000) {
            c1.webSocket("/ws") {
                next() // initial
                val other = async {
                    c1.webSocket("/ws") {
                        send(frame(ClientMessage.Hello("P2")))
                        send(frame(ClientMessage.Cmd(Command.Damage(1, 1))))
                    }
                }
                var m = next()
                while (!(m is ServerMessage.State && m.state.log.isNotEmpty())) m = next()
                other.await()
                assertEquals("P2", m.state.log[0].who)
            }
        }
    }

    @Test fun concurrentEditsBothApply() = testApplication {
        setup(newSession())
        val c = createClient { install(WebSockets) }
        withTimeout(10_000) {
            c.webSocket("/ws") {
                next()
                val editors = (1..2).map { i ->
                    async {
                        c.webSocket("/ws") {
                            send(frame(ClientMessage.Hello("P$i")))
                            send(frame(ClientMessage.Cmd(Command.Damage(1, 1))))
                            // stay open until we see both applied
                            while (true) {
                                val m = next()
                                if (m is ServerMessage.State && m.state.cards.single().card.damage == 2) break
                            }
                        }
                    }
                }
                var m = next()
                while (!(m is ServerMessage.State && m.state.cards.single().card.damage == 2)) m = next()
                editors.awaitAll()
            }
        }
    }

    @Test fun badCommandReturnsError() = testApplication {
        setup(newSession())
        val c = createClient { install(WebSockets) }
        c.webSocket("/ws") {
            next()
            send(frame(ClientMessage.Cmd(Command.Damage(999, 1))))
            assertIs<ServerMessage.Error>(next())
            send(Frame.Text("not json"))
            val e = next()
            assertEquals("bad message", (e as ServerMessage.Error).message)
        }
    }

    @Test fun oversizedFrameClosesTheConnection() = testApplication {
        val session = newSession()
        setup(session)
        val c = createClient { install(WebSockets) }
        withTimeout(10_000) {
            c.webSocket("/ws") {
                next()
                send(frame(ClientMessage.Hello("x".repeat(70_000))))
                // The server drops the connection instead of reading the frame.
                while (true) {
                    val r = incoming.receiveCatching()
                    if (r.isClosed) break
                }
            }
        }
    }

    @Test fun nextPortWhenTheFirstIsTaken() {
        val db = CardDb(emptyList())
        val a = TableServer(GameSession(db), db, 8085)
        val b = TableServer(GameSession(db), db, 8085)
        try {
            val pa = a.start()
            val pb = b.start()
            assertTrue(pb > pa, "second server on a later port: $pa, $pb")
        } finally {
            b.stop(); a.stop()
        }
    }
}
