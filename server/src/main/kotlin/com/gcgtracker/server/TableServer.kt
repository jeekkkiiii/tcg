package com.gcgtracker.server

import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.cards.CardKind
import com.gcgtracker.core.cards.CardKinds
import com.gcgtracker.core.game.GameSession
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import com.gcgtracker.core.cards.CardDef
import java.net.BindException
import kotlin.time.Duration.Companion.seconds

private const val MAX_NAME = 24
private const val MAX_PORT = 8090

/** Largest WebSocket frame accepted; real messages are well under 1 KB. */
private const val MAX_FRAME = 65_536L

/** A raw camera frame (PNG) and the setup JSON it was taken with, for tuning detection off-device. */
data class DebugSnapshot(val png: ByteArray, val setupJson: String, val takenAtMs: Long)

fun Application.tableModule(session: GameSession, cardDb: CardDb, snapshot: () -> DebugSnapshot? = { null }) {
    install(WebSockets) {
        maxFrameSize = MAX_FRAME
        // Pings find phones that vanished (Wi-Fi off, browser killed) and drop their sessions.
        pingPeriod = 15.seconds
        timeout = 30.seconds
    }
    routing {
        get("/api/cards") {
            val q = call.request.queryParameters["q"].orEmpty()
            val kindsParam = call.request.queryParameters["kinds"]
            val kinds: Set<CardKind> = if (kindsParam.isNullOrBlank()) {
                CardKinds.TABLE
            } else {
                val parsed = kindsParam.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { n ->
                    CardKind.entries.firstOrNull { it.name == n }
                        ?: return@get call.respond(HttpStatusCode.BadRequest, "unknown kind: $n")
                }
                parsed.toSet()
            }
            val result = if (q.isBlank()) emptyList() else cardDb.search(q, kinds, 20)
            call.respondText(
                ProtocolJson.encodeToString(ListSerializer(CardDef.serializer()), result),
                ContentType.Application.Json,
            )
        }
        get("/api/state") {
            call.respondText(
                ProtocolJson.encodeToString(com.gcgtracker.core.game.GameView.serializer(), session.view.value),
                ContentType.Application.Json,
            )
        }
        webSocket("/ws") {
            var author = "Phone"
            fun enc(m: ServerMessage) = Frame.Text(ProtocolJson.encodeToString(ServerMessage.serializer(), m))
            val pusher = launch {
                session.view.collect { outgoing.send(enc(ServerMessage.State(it))) }
            }
            try {
                for (frame in incoming) {
                    if (frame !is Frame.Text) continue
                    val msg = try {
                        ProtocolJson.decodeFromString(ClientMessage.serializer(), frame.readText())
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        outgoing.send(enc(ServerMessage.Error("bad message")))
                        continue
                    }
                    when (msg) {
                        is ClientMessage.Hello -> author = msg.name.trim().take(MAX_NAME).trim().ifBlank { "Phone" }
                        is ClientMessage.Cmd -> session.apply(msg.command, author).onFailure {
                            outgoing.send(enc(ServerMessage.Error(it.message ?: "failed")))
                        }
                    }
                }
            } finally {
                pusher.cancel()
            }
        }
        get("/debug/snapshot.png") {
            val snap = snapshot() ?: return@get call.respond(HttpStatusCode.NotFound)
            call.response.headers.append("Cache-Control", "no-store")
            call.respondBytes(snap.png, ContentType.Image.PNG)
        }
        get("/debug/setup.json") {
            val snap = snapshot() ?: return@get call.respond(HttpStatusCode.NotFound)
            call.response.headers.append("Cache-Control", "no-store")
            call.respondText(snap.setupJson, ContentType.Application.Json)
        }
        get("/debug") {
            val snap = snapshot()
            call.response.headers.append("Cache-Control", "no-store")
            call.respondText(debugPage(snap), ContentType.Text.Html)
        }
        staticResources("/", "web")
    }
}

private fun debugPage(snap: DebugSnapshot?): String {
    val body = if (snap == null) {
        "<p>No snapshot yet \u2014 tap Snapshot on the tablet</p>"
    } else {
        val time = java.time.Instant.ofEpochMilli(snap.takenAtMs).toString()
        "<p>Taken $time</p>" +
            "<p><a href=\"/debug/snapshot.png\" download=\"snapshot.png\">Download snapshot.png</a></p>" +
            "<p><a href=\"/debug/setup.json\" download=\"setup.json\">Download setup.json</a></p>"
    }
    return "<!doctype html><html><head><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
        "<title>Debug snapshot</title>" +
        "<style>body{font-family:sans-serif;margin:24px}a{display:block;font-size:24px;padding:16px 0}</style>" +
        "</head><body><h1>Debug snapshot</h1>$body</body></html>"
}

class TableServer(
    private val session: GameSession,
    private val cardDb: CardDb,
    private val preferredPort: Int = 8080,
    private val snapshot: () -> DebugSnapshot? = { null },
) {
    private var engine: EmbeddedServer<*, *>? = null

    /**
     * Binds 0.0.0.0 on the first free port in preferredPort..8090; returns it. Only "address in
     * use" moves on to the next port; any other failure is logged and rethrown.
     */
    @Synchronized
    fun start(): Int {
        check(engine == null) { "already started" }
        val last = maxOf(preferredPort, MAX_PORT)
        for (port in preferredPort..last) {
            val e = embeddedServer(CIO, port = port, host = "0.0.0.0") { tableModule(session, cardDb, snapshot) }
            try {
                e.start(wait = false)
                engine = e
                return port
            } catch (ex: Exception) {
                try {
                    e.stop(0, 0)
                } catch (_: Exception) {
                    // nothing was started
                }
                if (!ex.isBindFailure()) {
                    System.err.println("TableServer: failed to start on port $port: $ex")
                    ex.printStackTrace()
                    throw ex
                }
            }
        }
        throw IllegalStateException("no free port in $preferredPort..$last")
    }

    @Synchronized
    fun stop() {
        engine?.stop(500, 1000)
        engine = null
    }
}

private fun Throwable.isBindFailure(): Boolean = generateSequence(this) { it.cause }.any {
    it is BindException || it.message?.contains("address already in use", ignoreCase = true) == true
}
