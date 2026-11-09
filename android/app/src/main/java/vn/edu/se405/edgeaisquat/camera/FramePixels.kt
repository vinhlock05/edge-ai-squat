package vn.edu.se405.edgeaisquat.camera

import android.graphics.Matrix
import java.nio.ByteBuffer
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
    val base = bytes.position()
    val lastByte = base.toLong() + (height - 1L) * rowStride + (width - 1L) * pixelStride + 3
    require(lastByte < bytes.limit()) { "RGBA plane is shorter than its declared strides" }
    for (y in 0 until height) {
        for (x in 0 until width) {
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
    }
    return (rotatedWidth to rotatedHeight) to pixels
}
