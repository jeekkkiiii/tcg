package com.gcgtracker.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import android.util.Size
import android.view.View
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.view.TransformExperimental
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.camera.view.transform.OutputTransform
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opencv.android.Utils
import org.opencv.core.Mat
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Executors

/**
 * Back camera → [previewView] plus an RGBA analysis stream delivered to [onFrame] on one
 * background thread.
 *
 * Preview and ImageAnalysis (4:3, target 1920×1440, keep-only-latest, RGBA_8888, rotation
 * applied so frames are upright) are bound in one [UseCaseGroup] with the PreviewView's
 * [androidx.camera.core.ViewPort], so the analysis crop rect matches what the preview shows.
 * [onFrame] receives a reusable CV_8UC4 Mat that is only valid during the call.
 *
 * [imageToView] maps analysis-image pixels to PreviewView pixels (null until both the first frame
 * and the preview are ready). [close] unbinds the camera; [onClose] then runs on the analysis
 * thread after the last frame, which is where frame consumers should free native resources.
 * Create and close on the main thread.
 */
@OptIn(markerClass = [TransformExperimental::class])
class CameraPipeline(
    ctx: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val onFrame: (rgba: Mat, nowMs: Long) -> Unit,
    private val onClose: () -> Unit = {},
) {
    private val appContext = ctx.applicationContext
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "camera-analysis") }

    /** [executor], but a task offered after [close] is dropped instead of throwing in CameraX's thread. */
    private val analysisExecutor = Executor { r ->
        try {
            executor.execute(r)
        } catch (_: RejectedExecutionException) {
        }
    }
    private val converter = FrameConverter()

    /** Guards [converter]'s Mat between the analysis thread (writes) and [latestFrameBitmap] (reads). */
    private val frameLock = Any()
    private var hasFrame = false

    private val _imageToView = MutableStateFlow<Matrix?>(null)
    val imageToView: StateFlow<Matrix?> = _imageToView.asStateFlow()

    /** Size of the upright analysis frames, once the first one arrived. */
    private val _imageSize = MutableStateFlow<Size?>(null)
    val imageSize: StateFlow<Size?> = _imageSize.asStateFlow()

    /** Image → normalized viewport transform of the latest frame; read on the main thread. */
    @Volatile private var imageTransform: OutputTransform? = null
    private var imageTransformKey: List<Any>? = null

    private val transformFactory = ImageProxyTransformFactory().apply {
        setUsingCropRect(true)
        setUsingRotationDegrees(true)
    }

    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    @Volatile private var closed = false

    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        bindIfReady()
        updateImageToView()
    }
    private val streamObserver = Observer<PreviewView.StreamState> { updateImageToView() }

    init {
        previewView.addOnLayoutChangeListener(layoutListener)
        previewView.previewStreamState.observe(lifecycleOwner, streamObserver)
        val future = ProcessCameraProvider.getInstance(appContext)
        future.addListener({
            if (closed) return@addListener
            provider = try {
                future.get()
            } catch (e: Exception) {
                Log.e(TAG, "camera provider unavailable", e)
                return@addListener
            }
            bindIfReady()
        }, ContextCompat.getMainExecutor(appContext))
    }

    @MainThread
    private fun bindIfReady() {
        if (closed || analysis != null) return
        val p = provider ?: return
        val viewPort = previewView.viewPort ?: return // null until the view is laid out
        val rotation = previewView.display?.rotation ?: return
        val selector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
            )
            .build()
        val pv = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build())
            .setTargetRotation(rotation)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val ia = ImageAnalysis.Builder()
            .setResolutionSelector(selector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .setTargetRotation(rotation)
            .build()
            .also { it.setAnalyzer(analysisExecutor, ::analyze) }
        val group = UseCaseGroup.Builder().setViewPort(viewPort).addUseCase(pv).addUseCase(ia).build()
        try {
            p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, group)
            preview = pv
            analysis = ia
        } catch (e: Exception) {
            Log.e(TAG, "could not bind the back camera", e)
            ia.clearAnalyzer()
        }
    }

    private fun analyze(image: ImageProxy) {
        if (closed) {
            image.close()
            return
        }
        val frame: Mat
        try {
            trackImageTransform(image)
            synchronized(frameLock) {
                frame = converter.convert(image)
                hasFrame = true
            }
        } catch (e: Exception) {
            warnLimited("frame conversion failed", e)
            return
        } finally {
            image.close()
        }
        try {
            onFrame(frame, System.currentTimeMillis())
        } catch (e: Exception) {
            warnLimited("frame callback failed", e)
        }
    }

    private var lastWarnMs = 0L

    /** Logs at most one per-frame failure every 5 s (analysis thread only). */
    private fun warnLimited(msg: String, e: Exception) {
        val now = System.currentTimeMillis()
        if (now - lastWarnMs < 5_000) return
        lastWarnMs = now
        Log.w(TAG, msg, e)
    }

    private fun trackImageTransform(image: ImageProxy) {
        val key = listOf(image.width, image.height, image.cropRect, image.imageInfo.rotationDegrees)
        if (key == imageTransformKey) return
        imageTransformKey = key
        imageTransform = transformFactory.getOutputTransform(image)
        _imageSize.value = Size(image.width, image.height)
        previewView.post { updateImageToView() }
    }

    @MainThread
    private fun updateImageToView() {
        if (closed) return
        val source = imageTransform ?: return
        val target = previewView.outputTransform ?: return
        val m = Matrix()
        CoordinateTransform(source, target).transform(m)
        if (m != _imageToView.value) _imageToView.value = m
    }

    /** A copy of the latest analysis frame (upright, analysis-image pixels), or null before the first. */
    fun latestFrameBitmap(): Bitmap? = withLatestFrame { mat ->
        createBitmap(mat.cols(), mat.rows()).also { Utils.matToBitmap(mat, it) }
    }

    /**
     * Runs [block] on the latest RGBA frame while the analysis thread is kept from overwriting it.
     * The Mat must not escape [block]. Returns null before the first frame or after [close].
     */
    fun <T> withLatestFrame(block: (Mat) -> T): T? = synchronized(frameLock) {
        if (!hasFrame || closed) null else block(converter.mat)
    }

    @MainThread
    fun close() {
        if (closed) return
        closed = true
        previewView.removeOnLayoutChangeListener(layoutListener)
        previewView.previewStreamState.removeObserver(streamObserver)
        analysis?.clearAnalyzer()
        provider?.let { p -> listOfNotNull(preview, analysis).forEach { p.unbind(it) } }
        analysis = null
        preview = null
        _imageToView.value = null
        // Queued after any running frame; the executor finishes it and then stops.
        executor.execute {
            try {
                onClose()
            } catch (e: Exception) {
                Log.w(TAG, "close callback failed", e)
            }
            synchronized(frameLock) {
                hasFrame = false
                converter.release()
            }
        }
        executor.shutdown()
    }

    private companion object {
        const val TAG = "CameraPipeline"
    }
}
