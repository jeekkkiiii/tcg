package com.gcgtracker.app.table

import android.util.Size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.gcgtracker.app.AppGraph
import com.gcgtracker.app.camera.newSessionDetectionLoop
import com.gcgtracker.app.camera.rememberCameraPipeline
import com.gcgtracker.app.camera.rememberPreviewView
import com.gcgtracker.app.net.LocalAddress
import com.gcgtracker.app.setup.ImageSize
import com.gcgtracker.app.setup.SetupLogic
import com.gcgtracker.core.game.TrackStatus
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Placeholder until the live overlay (Task 11): the camera runs card detection into the session
 * so phones see the game, and the setup can be reopened.
 */
@Composable
fun TableScreen(onOpenSetup: () -> Unit) {
    val previewView = rememberPreviewView()
    val loop = remember { newSessionDetectionLoop() }
    val pipeline = rememberCameraPipeline(previewView, onFrame = loop::onFrame, onClose = loop::release)
    val frameSize by (pipeline?.imageSize ?: NO_SIZE).collectAsState()
    val tappedSize by AppGraph.setupImageSize.collectAsState()
    val cameraChanged = !SetupLogic.cameraMatches(tappedSize, frameSize?.let { ImageSize(it.width, it.height) })
    val view by AppGraph.session.view.collectAsState()
    val port by AppGraph.port.collectAsState()
    val address = remember(port) { LocalAddress.current() }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        if (cameraChanged) CameraChangedBanner(onOpenSetup, Modifier.align(Alignment.TopCenter))
        Column(
            Modifier
                .align(Alignment.Center)
                .safeDrawingPadding()
                .background(Color(0xCC000000), RoundedCornerShape(12.dp))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Table view coming next", color = Color.White, style = MaterialTheme.typography.headlineSmall)
            val visible = view.cards.count { it.card.status == TrackStatus.VISIBLE }
            Text("Cards in view: $visible", color = Color.White)
            val url = when {
                port == null -> "Phone server starting…"
                address == null -> "Connect the tablet to Wi-Fi"
                else -> "Phones: http://$address:$port"
            }
            Text(url, color = Color.White)
            Button(onClick = onOpenSetup) { Text("Setup") }
        }
    }
}

private val NO_SIZE = MutableStateFlow<Size?>(null)

/** Shown when frames no longer have the size the setup's corners were tapped in; detection is paused. */
@Composable
fun CameraChangedBanner(onOpenSetup: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .safeDrawingPadding()
            .padding(16.dp)
            .background(Color(0xFFB71C1C), RoundedCornerShape(8.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Camera view changed — redo setup", color = Color.White)
        Button(onClick = onOpenSetup) { Text("Setup") }
    }
}
