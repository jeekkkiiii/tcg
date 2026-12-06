package com.gcgtracker.app.table

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import com.gcgtracker.core.game.TrackStatus

/**
 * Placeholder until the live overlay (Task 11): the camera runs card detection into the session
 * so phones see the game, and the setup can be reopened.
 */
@Composable
fun TableScreen(onOpenSetup: () -> Unit) {
    val previewView = rememberPreviewView()
    val loop = remember { newSessionDetectionLoop() }
    rememberCameraPipeline(previewView, onFrame = loop::onFrame, onClose = loop::release)
    val view by AppGraph.session.view.collectAsState()
    val port by AppGraph.port.collectAsState()
    val address = remember(port) { LocalAddress.current() }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        Column(
            Modifier
                .align(Alignment.Center)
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
