package com.gcgtracker.app.camera

import java.nio.ByteBuffer

/** Copies strided RGBA_8888 pixels into a tightly packed array (width × height × 4 bytes). */
object RgbaPacking {
    /**
     * [src] holds the image plane (absolute indexing from 0; its position is ignored). Row `y`
     * starts at `y * rowStride`, pixel `x` at `x * pixelStride` within the row. The last row
     * may be shorter than [rowStride] (camera buffers often omit its padding).
     */
    fun pack(src: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int, dst: ByteArray) {
        require(width > 0 && height > 0) { "empty image ${width}x$height" }
        require(pixelStride >= 4 && rowStride >= width * pixelStride - (pixelStride - 4)) {
            "bad strides: rowStride $rowStride, pixelStride $pixelStride for width $width"
        }
        val needed = (height - 1).toLong() * rowStride + (width - 1).toLong() * pixelStride + 4
        require(src.capacity() >= needed) { "plane too small: ${src.capacity()} < $needed" }
        require(dst.size >= width * height * 4) { "destination too small: ${dst.size}" }
        val buf = src.duplicate()
        var o = 0
        for (y in 0 until height) {
            val row = y * rowStride
            if (pixelStride == 4) {
                buf.position(row)
                buf.get(dst, o, width * 4)
                o += width * 4
            } else {
                for (x in 0 until width) {
                    val p = row + x * pixelStride
                    dst[o++] = buf.get(p); dst[o++] = buf.get(p + 1); dst[o++] = buf.get(p + 2); dst[o++] = buf.get(p + 3)
                }
            }
        }
    }
}
