package com.mediaremote.app.remote.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.EnumMap

/**
 * Pure ZXing luminance decoder shared by the Camera2 QR scanner and JVM tests.
 * The camera frame is already reduced to its Y (luminance) plane, so no RGB
 * conversion is needed. A second 90-degree attempt supports back cameras whose
 * sensor orientation differs from the device orientation.
 */
object RemoteQrDecoder {
    private val hints: Map<DecodeHintType, Any> = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
        put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
        put(DecodeHintType.TRY_HARDER, true)
    }

    fun decodeLuminance(
        luminance: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int = 0
    ): String? {
        if (width <= 0 || height <= 0 || luminance.size < width * height) return null
        decodeOnce(luminance, width, height)?.let { return it }
        if (rotationDegrees % 180 != 0) {
            val rotated = rotateClockwise90(luminance, width, height)
            decodeOnce(rotated.data, rotated.width, rotated.height)?.let { return it }
        }
        return null
    }

    /** Builds the Y-plane luminance byte array from Camera2 YUV planes. */
    fun luminanceFromYPlane(
        planeBuffer: java.nio.ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ByteArray? {
        if (width <= 0 || height <= 0 || rowStride < width || pixelStride <= 0) return null
        val buffer = planeBuffer.duplicate()
        buffer.rewind()
        val luminance = ByteArray(width * height)
        val required = (height - 1).toLong() * rowStride + (width - 1).toLong() * pixelStride + 1
        if (required > buffer.remaining()) return null
        for (row in 0 until height) {
            var src = row * rowStride
            var dst = row * width
            for (col in 0 until width) {
                luminance[dst++] = buffer.get(src)
                src += pixelStride
            }
        }
        return luminance
    }

    private fun decodeOnce(luminance: ByteArray, width: Int, height: Int): String? {
        return try {
            val source = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
            val reader = MultiFormatReader().apply { setHints(hints) }
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val result = reader.decode(bitmap)
            result.text
        } catch (_: Exception) {
            null
        }
    }

    internal data class RotatedLuminance(val data: ByteArray, val width: Int, val height: Int)

    internal fun rotateClockwise90(luminance: ByteArray, width: Int, height: Int): RotatedLuminance {
        val out = ByteArray(width * height)
        val newWidth = height
        val newHeight = width
        for (y in 0 until height) {
            for (x in 0 until width) {
                val newX = height - 1 - y
                val newY = x
                out[newY * newWidth + newX] = luminance[y * width + x]
            }
        }
        return RotatedLuminance(out, newWidth, newHeight)
    }
}
