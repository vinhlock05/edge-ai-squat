package vn.edu.se405.edgeaisquat.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class FramePixelsTest {
    private fun rgbaPlane(): ByteBuffer {
        // 2x3 pixels, two padding bytes on each row, and one leading byte.
        val bytes = ByteBuffer.allocate(31)
        bytes.position(1)
        for (y in 0..2) for (x in 0..1) {
            val index = 1 + y * 10 + x * 4
            bytes.put(index, (y * 2 + x + 1).toByte())
            bytes.put(index + 1, 0)
            bytes.put(index + 2, 0)
            bytes.put(index + 3, 255.toByte())
        }
        return bytes
    }

    @Test fun rotatesPixelsInAllFourDirectionsWithPadding() {
        val expected = mapOf(
            0 to listOf(1, 2, 3, 4, 5, 6),
            90 to listOf(5, 3, 1, 6, 4, 2),
            180 to listOf(6, 5, 4, 3, 2, 1),
            270 to listOf(2, 4, 6, 1, 3, 5),
        )
        for ((rotation, redChannels) in expected) {
            val (dimensions, pixels) = copyRotatedRgba(rgbaPlane(), 2, 3, 10, 4, rotation)
            assertEquals(if (rotation == 90 || rotation == 270) 3 to 2 else 2 to 3, dimensions)
            assertArrayEquals(redChannels.map { 0xff000000.toInt() or (it shl 16) }.toIntArray(), pixels)
        }
    }

    @Test fun convertsDistinctRgbaChannelsToArgbWithoutSwapping() {
        val bytes = ByteBuffer.wrap(byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50, 0x60, 0x70, 0x7f))
        val (dimensions, pixels) = copyRotatedRgba(bytes, 2, 1, 8, 4, 90)
        assertEquals(1 to 2, dimensions)
        assertArrayEquals(intArrayOf(0x40102030, 0x7f506070), pixels)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncatedPlane() {
        copyRotatedRgba(ByteBuffer.allocate(5), 2, 2, 8, 4, 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedRotation() {
        copyRotatedRgba(rgbaPlane(), 2, 3, 10, 4, 45)
    }
}
