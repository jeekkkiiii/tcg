package com.gcgtracker.app.table

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import com.gcgtracker.app.AppGraph
import com.gcgtracker.app.net.LocalAddress
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val QR_PX = 512
private const val ADDRESS_REFRESH_MS = 5_000L

/**
 * The Join dialog wired to the app: looks the tablet's address up off the main thread (again
 * every 5 s while open, so joining Wi-Fi meanwhile shows up) and follows the server's port.
 */
@Composable
internal fun JoinDialogHost(onDismiss: () -> Unit) {
    val port by AppGraph.port.collectAsState()
    var address by remember { mutableStateOf<String?>(null) }
    var looked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            address = withContext(Dispatchers.IO) { LocalAddress.current() }
            looked = true
            delay(ADDRESS_REFRESH_MS)
        }
    }
    JoinDialog(if (looked) JoinInfo.of(address, port) else null, onDismiss)
}

/**
 * A QR code (512 px) and the phone page's URL in large text, or why there is none yet ("Connect
 * the tablet to Wi-Fi", "Starting server…"). [info] null means the address is still being looked up.
 */
@Composable
fun JoinDialog(info: JoinInfo?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join from a phone") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (info) {
                    null -> Text("Looking up the tablet's address…")
                    is JoinInfo.Ready -> {
                        Text("Scan with the phone's camera, or open:")
                        QrImage(info.url)
                        Text(
                            info.url,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Text("The phone must be on the same Wi-Fi as the tablet.", style = MaterialTheme.typography.bodySmall)
                    }
                    else -> Text(info.message, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun QrImage(url: String) {
    val bitmap by produceState<Bitmap?>(null, url) { value = withContext(Dispatchers.Default) { qrBitmap(url) } }
    Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
        bitmap?.let {
            Image(
                it.asImageBitmap(),
                contentDescription = "QR code for $url",
                filterQuality = FilterQuality.None,
                modifier = Modifier.size(280.dp),
            )
        }
    }
}

/** [text] as a black-on-white QR code, [size] px square, with a one-module quiet zone. */
private fun qrBitmap(text: String, size: Int = QR_PX): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h) { i -> if (matrix.get(i % w, i / w)) BLACK else WHITE }
    return createBitmap(w, h).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
}

private const val BLACK = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
