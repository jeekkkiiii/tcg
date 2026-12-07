package com.gcgtracker.app.camera

import com.gcgtracker.core.track.Detection
import com.gcgtracker.core.track.TableSetup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Runs the card detector on each analyzed frame and feeds the result to the game session.
 *
 * Every call happens on the single analyzer thread, so the detector is created, used and
 * released on that thread only: when [setup] returns a different setup than the current
 * detector's, the old detector is released before the new one is created, and a released
 * detector can never be used. Without a setup (or when the setup's corners are degenerate)
 * every frame still reports an empty detection list, because the tracker ages out lost cards
 * only when frames arrive. A frame whose detection throws is skipped (not reported as an
 * empty table) and the failure is logged at most once per [WARN_INTERVAL_MS]; the same goes for
 * an unexpected failure to create the detector, which is retried on the next frame.
 *
 * A frame for which [frameAccepted] is false (e.g. its size no longer matches the setup's) is
 * dropped entirely: no detection and no report, so a stale setup neither invents cards nor ages
 * real ones out. The detector is released until frames are accepted again.
 */
class DetectionLoop<F>(
    private val setup: () -> TableSetup?,
    private val frameAccepted: (F) -> Boolean = { true },
    private val create: (TableSetup) -> Detector<F>,
    private val onDetections: (List<Detection>, Long) -> Unit,
    private val warn: (String, Throwable?) -> Unit,
) {
    interface Detector<F> {
        fun detect(frame: F): List<Detection>
        fun release()
    }

    private val _lastDetections = MutableStateFlow<List<Detection>>(emptyList())

    /** The raw detector output of the latest processed frame (for the debug overlay). */
    val lastDetections: StateFlow<List<Detection>> = _lastDetections.asStateFlow()

    private var detector: Detector<F>? = null
    private var detectorSetup: TableSetup? = null
    private var hasDetectorSetup = false
    private var released = false
    private var lastWarnMs = Long.MIN_VALUE

    fun onFrame(frame: F, nowMs: Long) {
        if (released) return
        if (!frameAccepted(frame)) {
            dropDetector()
            return
        }
        val dets = try {
            val d = detectorFor(setup())
            d?.detect(frame) ?: emptyList()
        } catch (e: Exception) {
            warnLimited("frame skipped: detection failed", e, nowMs)
            return
        }
        _lastDetections.value = dets
        onDetections(dets, nowMs)
    }

    /** Releases the detector; later frames are ignored. Call on the analyzer thread. */
    fun release() {
        released = true
        dropDetector()
    }

    /**
     * The detector for [s], created if needed. The result is remembered for [s] only when
     * creation succeeds or the setup is unusable (IllegalArgumentException: degenerate corners,
     * not retried). Any other failure propagates and creation is retried on a later frame.
     */
    private fun detectorFor(s: TableSetup?): Detector<F>? {
        if (hasDetectorSetup && s == detectorSetup) return detector
        dropDetector()
        val created = if (s == null) {
            null
        } else {
            try {
                create(s)
            } catch (e: IllegalArgumentException) {
                warn("no detection: the table setup is unusable (${e.message})", e)
                null
            }
        }
        detector = created
        detectorSetup = s
        hasDetectorSetup = true
        return created
    }

    private fun dropDetector() {
        val d = detector
        detector = null
        hasDetectorSetup = false
        detectorSetup = null
        d?.release()
    }

    private fun warnLimited(msg: String, e: Throwable, nowMs: Long) {
        if (lastWarnMs != Long.MIN_VALUE && nowMs - lastWarnMs <= WARN_INTERVAL_MS) return
        lastWarnMs = nowMs
        warn(msg, e)
    }

    companion object {
        const val WARN_INTERVAL_MS = 5_000L
    }
}
