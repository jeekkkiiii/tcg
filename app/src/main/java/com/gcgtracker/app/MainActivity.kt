package com.gcgtracker.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.gcgtracker.app.setup.SetupScreen
import com.gcgtracker.app.table.TableScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge everywhere (Android 15+ enforces it for targetSdk 35+); overlays pad for
        // the system bars with safeDrawingPadding while the camera preview stays full-bleed.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { AppContent() }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        AppGraph.saveNow()
    }
}

@Composable
private fun AppContent() {
    val context = LocalContext.current
    fun hasCamera() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    var granted by remember { mutableStateOf(hasCamera()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    // The user may grant it in the system settings and come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = hasCamera() }

    val setup by AppGraph.setup.collectAsState()
    var inSetup by rememberSaveable { mutableStateOf(false) }

    when {
        !AppGraph.openCvReady -> Message("The camera image library failed to load on this device.")
        !granted -> CameraPermissionScreen(onRequest = { launcher.launch(Manifest.permission.CAMERA) })
        setup == null || inSetup -> SetupScreen(
            onDone = { inSetup = false },
            onCancel = if (setup != null) ({ inSetup = false }) else null,
        )
        else -> TableScreen(onOpenSetup = { inSetup = true })
    }
}

@Composable
private fun CameraPermissionScreen(onRequest: () -> Unit) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Camera access needed", style = MaterialTheme.typography.headlineSmall)
            Text(
                "GCG Table Tracker watches the table through the back camera to find the cards in play. " +
                    "Video never leaves the tablet.",
            )
            Button(onClick = onRequest) { Text("Grant camera access") }
            TextButton(onClick = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }) { Text("Open app settings") }
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) { Text(text) }
}
