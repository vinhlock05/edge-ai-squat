package vn.edu.se405.edgeaisquat.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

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

    /** The per-pixel copy used for every measurement up to 24/12; new code must match it bit for bit. */
    private fun referenceCopy(
        bytes: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int, rotation: Int,
    ): IntArray {
        val rotatedWidth = if (rotation == 90 || rotation == 270) height else width
        val pixels = IntArray(width * height)
        val base = bytes.position()
        for (y in 0 until height) for (x in 0 until width) {
            val offset = base + y * rowStride + x * pixelStride
            val r = bytes.get(offset).toInt() and 255
            val g = bytes.get(offset + 1).toInt() and 255
            val b = bytes.get(offset + 2).toInt() and 255
            val a = bytes.get(offset + 3).toInt() and 255
            val destination = when (rotation) {
                0 -> y * rotatedWidth + x
                90 -> x * rotatedWidth + height - 1 - y
                180 -> (height - 1 - y) * rotatedWidth + width - 1 - x
                else -> (width - 1 - x) * rotatedWidth + y
            }
            pixels[destination] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return pixels
    }

    /** Random plane that ends exactly after the last pixel, as camera planes may. */
    private fun randomPlane(
        width: Int, height: Int, rowStride: Int, pixelStride: Int, start: Int, direct: Boolean,
    ): ByteBuffer {
        val size = start + (height - 1) * rowStride + (width - 1) * pixelStride + 4
        val content = Random(20261225).nextBytes(size)
        val bytes = if (direct) ByteBuffer.allocateDirect(size) else ByteBuffer.allocate(size)
        bytes.put(content)
        bytes.position(start)
        return bytes
    }

    @Test fun matchesThePerPixelCopyForEveryRotationAndLayout() {
        val sizes = listOf(640 to 480, 7 to 5, 1 to 9, 9 to 1, 1 to 1)
        val paddings = listOf(0, 4, 64, 2, 3) // the last two are not whole pixels
        for ((width, height) in sizes) for (pixelStride in listOf(4, 5, 8)) for (padding in paddings)
            for (start in listOf(0, 1, 8)) for (direct in listOf(true, false)) {
                val rowStride = width * pixelStride + padding
                val plane = randomPlane(width, height, rowStride, pixelStride, start, direct)
                for (rotation in listOf(0, 90, 180, 270)) {
                    val (dimensions, pixels) = copyRotatedRgba(plane, width, height, rowStride, pixelStride, rotation)
                    val case = "${width}x$height stride $rowStride/$pixelStride start $start direct $direct rotation $rotation"
                    val sideways = rotation == 90 || rotation == 270
                    assertEquals(case, if (sideways) height to width else width to height, dimensions)
                    assertArrayEquals(case, referenceCopy(plane, width, height, rowStride, pixelStride, rotation), pixels)
                }
            }
    }

    @Test fun leavesTheCameraBufferUntouched() {
        val plane = randomPlane(6, 4, 24, 4, start = 8, direct = true)
        val limit = plane.limit()

        copyRotatedRgba(plane, 6, 4, 24, 4, 90)

        assertEquals(8, plane.position())
        assertEquals(limit, plane.limit())
        assertEquals(ByteOrder.BIG_ENDIAN, plane.order())
    }
}
