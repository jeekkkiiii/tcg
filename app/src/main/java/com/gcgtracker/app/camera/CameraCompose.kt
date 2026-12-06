package com.gcgtracker.app.camera

import android.graphics.Matrix
import android.util.Log
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.gcgtracker.app.AppGraph
import com.gcgtracker.app.setup.ImageSize
import com.gcgtracker.app.setup.SetupLogic
import com.gcgtracker.vision.CardDetector
import org.opencv.core.Mat

/** A PreviewView for camera screens (TextureView-backed so Compose overlays draw above it reliably). */
@Composable
fun rememberPreviewView(): PreviewView {
    val context = LocalContext.current
    return remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
}

/**
 * Starts a [CameraPipeline] on [previewView] while this is in the composition and closes it when
 * it leaves. Returns null until the pipeline exists. [onFrame] and [onClose] are captured when the
 * pipeline is created.
 */
@Composable
fun rememberCameraPipeline(
    previewView: PreviewView,
    onFrame: (Mat, Long) -> Unit = { _, _ -> },
    onClose: () -> Unit = {},
): CameraPipeline? {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var pipeline by remember { mutableStateOf<CameraPipeline?>(null) }
    DisposableEffect(previewView, lifecycleOwner) {
        val p = CameraPipeline(context, lifecycleOwner, previewView, onFrame, onClose)
        pipeline = p
        onDispose {
            p.close()
            pipeline = null
        }
    }
    return pipeline
}

/**
 * A detection loop feeding [AppGraph.session] with [CardDetector] results for the current
 * [AppGraph.setup]. Run it from a [CameraPipeline] (onFrame = [DetectionLoop.onFrame],
 * onClose = [DetectionLoop.release]) so the detector lives and dies on the analysis thread.
 */
fun newSessionDetectionLoop(): DetectionLoop<Mat> = DetectionLoop(
    setup = { AppGraph.setup.value },
    // Corners tapped in a different frame size (rotation, resolution) must not be used.
    frameAccepted = { frame -> SetupLogic.cameraMatches(AppGraph.setupImageSize.value, ImageSize(frame.cols(), frame.rows())) },
    create = { s ->
        val d = CardDetector(s)
        object : DetectionLoop.Detector<Mat> {
            override fun detect(frame: Mat) = d.detect(frame)
            override fun release() = d.release()
        }
    },
    onDetections = { dets, now -> AppGraph.session.onDetections(dets, now) },
    warn = { msg, e -> Log.w("DetectionLoop", msg, e) },
)

/** [Matrix] values as a pure [PointTransform]. */
fun Matrix.toPointTransform(): PointTransform = PointTransform(FloatArray(9).also { getValues(it) })
