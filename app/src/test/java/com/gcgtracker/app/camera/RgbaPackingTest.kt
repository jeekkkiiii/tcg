package com.gcgtracker.app.camera

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class RgbaPackingTest {
    @Test
    fun dropsRowPadding() {
        // 2×2 image, rowStride 12 (4 bytes of padding per row); the last row has no padding.
        val src = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 99, 99, 99, 99, 9, 10, 11, 12, 13, 14, 15, 16))
        val dst = ByteArray(16)
        RgbaPacking.pack(src, width = 2, height = 2, rowStride = 12, pixelStride = 4, dst = dst)
        assertContentEquals(ByteArray(16) { (it + 1).toByte() }, dst)
    }

    @Test
    fun honoursPixelStride() {
        // 2×1 image with 8-byte pixel stride: 4 bytes of RGBA then 4 bytes of gap.
        val src = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 0, 0, 0, 0, 5, 6, 7, 8))
        val dst = ByteArray(8)
        RgbaPacking.pack(src, width = 2, height = 1, rowStride = 16, pixelStride = 8, dst = dst)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), dst)
    }

    @Test
    fun ignoresBufferPosition() {
        val src = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4)).also { it.position(4) }
        val dst = ByteArray(4)
        RgbaPacking.pack(src, 1, 1, 4, 4, dst)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), dst)
    }

    @Test
    fun rejectsTooSmallBuffers() {
        assertFailsWith<IllegalArgumentException> { RgbaPacking.pack(ByteBuffer.allocate(7), 2, 1, 8, 4, ByteArray(8)) }
        assertFailsWith<IllegalArgumentException> { RgbaPacking.pack(ByteBuffer.allocate(8), 2, 1, 8, 4, ByteArray(7)) }
    }
}
