package com.gcgtracker.app.camera

import android.graphics.PixelFormat
import androidx.camera.core.ImageProxy
import org.opencv.core.CvType
import org.opencv.core.Mat

/**
 * Copies CameraX RGBA_8888 frames into one reusable CV_8UC4 [Mat], dropping row padding
 * (rowStride > width × 4) and honouring the pixel stride. Does not close the [ImageProxy].
 * Not thread-safe; call [release] when done.
 */
class FrameConverter {
    val mat = Mat()
    private var packed = ByteArray(0)

    /** Fills [mat] from [image] and returns it. */
    fun convert(image: ImageProxy): Mat {
        require(image.format == PixelFormat.RGBA_8888) { "expected RGBA_8888, got format ${image.format}" }
        val plane = image.planes[0]
        val w = image.width
        val h = image.height
        val buffer = plane.buffer
        if (plane.pixelStride == 4 && buffer.isDirect) {
            // Wrap the camera buffer without copying (OpenCV honours the row step), then copy once.
            val wrapped = Mat(h, w, CvType.CV_8UC4, buffer, plane.rowStride.toLong())
            try {
                wrapped.copyTo(mat)
            } finally {
                wrapped.release()
            }
        } else {
            val size = w * h * 4
            if (packed.size != size) packed = ByteArray(size)
            RgbaPacking.pack(buffer, w, h, plane.rowStride, plane.pixelStride, packed)
            mat.create(h, w, CvType.CV_8UC4)
            mat.put(0, 0, packed)
        }
        return mat
    }

    fun release() {
        mat.release()
        packed = ByteArray(0)
    }
}
