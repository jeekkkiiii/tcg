package com.gcgtracker.app.table

import android.graphics.Matrix
import android.util.Log
import android.util.Size
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.gcgtracker.app.AppGraph
import com.gcgtracker.app.camera.newSessionDetectionLoop
import com.gcgtracker.app.camera.rememberCameraPipeline
import com.gcgtracker.app.camera.rememberPreviewView
import com.gcgtracker.app.camera.toPointTransform
import com.gcgtracker.app.setup.ImageSize
import com.gcgtracker.app.setup.SetupLogic
import com.gcgtracker.core.game.Command
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.vision.Homography
import com.gcgtracker.app.camera.CameraPipeline
import com.gcgtracker.app.net.LocalAddress
import com.gcgtracker.app.setup.SavedSetup
import com.gcgtracker.app.setup.SetupCodec
import com.gcgtracker.server.DebugSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Author of every edit made on the tablet. */
private const val TABLET = "Tablet"

/**
 * The live table: the camera (running card detection into the session) with each visible card's
 * stats floating over it, tap a card to edit it, the turn bar, prompts for cards that left the
 * table, the log drawer and the Join QR. Keeps the screen on while shown.
 */
@Composable
fun TableScreen(onOpenSetup: () -> Unit) {
    KeepScreenOn()
    val previewView = rememberPreviewView()
    val loop = remember { newSessionDetectionLoop() }
    val pipeline = rememberCameraPipeline(previewView, onFrame = loop::onFrame, onClose = loop::release)
    val frameSize by (pipeline?.imageSize ?: NO_SIZE).collectAsState()
    val imageToView by (pipeline?.imageToView ?: NO_MATRIX).collectAsState()
    val tappedSize by AppGraph.setupImageSize.collectAsState()
    val setup by AppGraph.setup.collectAsState()
    val view by AppGraph.session.view.collectAsState()
    val cameraChanged = !SetupLogic.cameraMatches(tappedSize, frameSize?.let { ImageSize(it.width, it.height) })

    val homography = rememberHomography(setup)
    val mapper = remember(homography, imageToView) {
        val h = homography ?: return@remember null
        val m = imageToView ?: return@remember null
        OverlayMapper(h::tableToImage, m.toPointTransform()::map)
    }

    var selectedId by rememberSaveable { mutableStateOf<Int?>(null) }
    var showLog by rememberSaveable { mutableStateOf(false) }
    var showDetections by remember { mutableStateOf(false) }
    // Only collected while shown, so the screen does not recompose per frame otherwise.
    val rawDetections by (if (showDetections) loop.lastDetections else NO_DETECTIONS).collectAsState()
    var showJoin by rememberSaveable { mutableStateOf(false) }
    var confirmNewGame by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val onCommand: (Command) -> Unit = remember(context) {
        { cmd ->
            AppGraph.session.apply(cmd, TABLET).onFailure {
                Log.w("TableScreen", "command $cmd failed: ${it.message}")
                Toast.makeText(context, "Couldn't do that: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // The preview and the overlay share the full-bleed bounds the image → view transform is for.
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        TableOverlay(
            // The setup's corners mean nothing in a different camera frame size: draw nothing then.
            mapper = mapper.takeUnless { cameraChanged },
            cards = view.cards,
            selectedId = selectedId,
            onSelect = { selectedId = it },
            modifier = Modifier.fillMaxSize(),
            detections = if (showDetections) rawDetections else emptyList(),
            tableAspect = setup?.tableAspect ?: 1f,
        )
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TopBar(
                view = view,
                // The turn shown: a double tap fails ("turn already ended") instead of skipping a turn.
                onEndTurn = { onCommand(Command.EndTurn(expectedTurn = view.turn)) },
                onUndo = { onCommand(Command.Undo) },
                onLog = { showLog = true },
                onJoin = { showJoin = true },
                onSetup = onOpenSetup,
                onNewGame = { confirmNewGame = true },
            )
            if (cameraChanged) CameraChangedBanner(onOpenSetup)
            PromptBanners(view.cards, onCommand)
        }
        if (showLog) {
            LogDrawer(
                view.log,
                showDetections = showDetections,
                onShowDetections = { showDetections = it },
                onSnapshot = {
                    val p = pipeline
                    if (p == null) {
                        Toast.makeText(context, "Camera not ready", Toast.LENGTH_SHORT).show()
                    } else {
                        scope.launch { takeSnapshot(context, p, tappedSize) }
                    }
                },
                onClose = { showLog = false },
            )
        }
    }

    val selected = selectedId?.let { id -> view.cards.firstOrNull { it.card.trackId == id } }
    if (selectedId != null && selected == null) {
        // The card was removed, ignored or re-linked away: close its sheet.
        LaunchedEffect(selectedId) { selectedId = null }
    }
    selected?.let { cv ->
        val linkName = cv.card.suggestedLink?.let { link ->
            view.cards.firstOrNull { it.card.trackId == link }?.card?.card?.name
        }
        EditSheet(cv, onCommand, onDismiss = { selectedId = null }, linkName = linkName)
    }
    if (showJoin) JoinDialogHost(onDismiss = { showJoin = false })
    if (confirmNewGame) {
        NewGameDialog(
            onConfirm = {
                confirmNewGame = false
                selectedId = null
                onCommand(Command.NewGame)
            },
            onDismiss = { confirmNewGame = false },
        )
    }
}

private val NO_SIZE = MutableStateFlow<Size?>(null)
private val NO_DETECTIONS = MutableStateFlow<List<com.gcgtracker.core.track.Detection>>(emptyList())
private val NO_MATRIX = MutableStateFlow<Matrix?>(null)

/** Sets FLAG_KEEP_SCREEN_ON on the window while in the composition. */
@Composable
private fun KeepScreenOn() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

/**
 * One [Homography] per setup (null without a usable setup). Its native Mat is released when the
 * setup changes or the screen leaves; [Homography.tableToImage] only reads cached arrays, so a
 * mapper still holding the old one stays safe to call.
 */
@Composable
private fun rememberHomography(setup: TableSetup?): Homography? = remember(setup) { HomographyHolder(setup) }.homography

private class HomographyHolder(setup: TableSetup?) : RememberObserver {
    val homography: Homography? = setup?.let {
        try {
            Homography(it)
        } catch (e: IllegalArgumentException) {
            Log.w("TableScreen", "unusable setup corners", e)
            null
        }
    }

    override fun onRemembered() {}
    override fun onForgotten() { homography?.release() }
    override fun onAbandoned() { homography?.release() }
}

/** Shown when frames no longer have the size the setup's corners were tapped in; detection is paused. */
@Composable
fun CameraChangedBanner(onOpenSetup: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .safeDrawingPadding()
            .background(Color(0xFFB71C1C), RoundedCornerShape(8.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Camera view changed — redo setup", color = Color.White)
        Button(onClick = onOpenSetup) { Text("Setup") }
    }
}

/**
 * Saves the latest raw camera frame (PNG) and the current setup as the debug snapshot, encoding
 * off the main thread, then tells the user where to download it.
 */
private suspend fun takeSnapshot(context: android.content.Context, pipeline: CameraPipeline, tappedSize: ImageSize?) {
    val setup = AppGraph.setup.value
    val png = withContext(Dispatchers.Default) {
        pipeline.latestFrameBitmap()?.let { bmp ->
            try {
                ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            } finally {
                bmp.recycle()
            }
        }
    }
    if (png == null || setup == null) {
        val why = if (png == null) "no camera frame yet" else "no table setup yet"
        Toast.makeText(context, "Couldn't take a snapshot: $why", Toast.LENGTH_SHORT).show()
        return
    }
    val json = SetupCodec.encode(SavedSetup(setup, tappedSize))
    val onDisk = AppGraph.saveSnapshot(DebugSnapshot(png, json, System.currentTimeMillis()))
    val address = withContext(Dispatchers.IO) { LocalAddress.current() }
    val port = AppGraph.port.value
    val where = if (address != null && port != null) "http://$address:$port/debug" else "the tablet's /debug page"
    val saved = if (onDisk) "Snapshot saved" else "Snapshot saved (memory only \u2014 will be lost on restart)"
    Toast.makeText(context, "$saved \u2014 on a phone open $where", Toast.LENGTH_LONG).show()
}
