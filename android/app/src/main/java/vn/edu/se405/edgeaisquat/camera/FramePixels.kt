package vn.edu.se405.edgeaisquat.camera

import android.graphics.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.telemetry.FrameTrace

/** App-owned ARGB pixels, already rotated clockwise into the target orientation. */
data class OrientedFrame(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val sourceTimestampNs: Long,
    val receivedMonoMs: Long,
    val lifecycleEpoch: Long,
    val sessionToken: SessionToken?,
    /** Snapshot of the sensor-to-buffer transform for this exact input frame. */
    val sensorToBuffer: Matrix,
    val pixels: IntArray,
    val trace: FrameTrace? = null,
)

/** Copies a CameraX RGBA plane; honors padding, buffer position and pixel stride. */
internal fun copyRotatedRgba(
    bytes: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
    rotation: Int,
): Pair<Pair<Int, Int>, IntArray> {
    require(width > 0 && height > 0 && rowStride > 0 && pixelStride >= 4)
    require(rotation in setOf(0, 90, 180, 270))
    val rotatedWidth = if (rotation == 90 || rotation == 270) height else width
    val rotatedHeight = if (rotation == 90 || rotation == 270) width else height
    val pixels = IntArray(rotatedWidth * rotatedHeight)
    val lastByte = bytes.position().toLong() + (height - 1L) * rowStride + (width - 1L) * pixelStride + 3
    require(lastByte < bytes.limit()) { "RGBA plane is shorter than its declared strides" }
    val rotated = when (rotation) {
        0 -> RotatedRows(first = 0, perRow = rotatedWidth, perColumn = 1)
        90 -> RotatedRows(first = height - 1, perRow = -1, perColumn = rotatedWidth)
        180 -> RotatedRows(first = pixels.size - 1, perRow = -rotatedWidth, perColumn = -1)
        else -> RotatedRows(first = (width - 1) * rotatedWidth, perRow = 1, perColumn = -rotatedWidth)
    }
    if (pixelStride == Int.SIZE_BYTES && rowStride % Int.SIZE_BYTES == 0) {
        copyPackedRows(bytes, width, height, rowStride / Int.SIZE_BYTES, rotated, pixels)
    } else {
        copyByteByByte(bytes, width, height, rowStride, pixelStride, rotated, pixels)
    }
    return (rotatedWidth to rotatedHeight) to pixels
}

/** Where source pixel (x, y) lands: first + y * perRow + x * perColumn. */
private class RotatedRows(val first: Int, val perRow: Int, val perColumn: Int)

/**
 * Usual CameraX layout: every pixel is one 32-bit word. Whole rows are read at once, because
 * one ByteBuffer call per channel cost about 42 ms per 640x480 frame on the phone (debug build).
 */
private fun copyPackedRows(
    bytes: ByteBuffer,
    width: Int,
    height: Int,
    rowWords: Int,
    rotated: RotatedRows,
    pixels: IntArray,
) {
    // A duplicate: the caller's position and byte order must not change.
    val words = bytes.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
    val row = IntArray(width)
    val step = rotated.perColumn
    for (y in 0 until height) {
        words.position(y * rowWords)
        words.get(row)
        var destination = rotated.first + y * rotated.perRow
        for (abgr in row) {
            // R, G, B, A bytes read as a little-endian word are ABGR; swap red and blue.
            pixels[destination] = (abgr and GREEN_AND_ALPHA) or ((abgr and 255) shl 16) or ((abgr ushr 16) and 255)
            destination += step
        }
    }
}

private const val GREEN_AND_ALPHA = 0xFF00FF00.toInt()

/** Any other stride. */
private fun copyByteByByte(
    bytes: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
    rotated: RotatedRows,
    pixels: IntArray,
) {
    val base = bytes.position()
    for (y in 0 until height) {
        for (x in 0 until width) {
            val offset = base + y * rowStride + x * pixelStride
            val r = bytes.get(offset).toInt() and 255
            val g = bytes.get(offset + 1).toInt() and 255
            val b = bytes.get(offset + 2).toInt() and 255
            val a = bytes.get(offset + 3).toInt() and 255
            pixels[rotated.first + y * rotated.perRow + x * rotated.perColumn] =
                (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
