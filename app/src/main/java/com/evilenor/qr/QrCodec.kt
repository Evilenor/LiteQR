// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.graphics.Bitmap
import android.media.Image
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.EnumMap

/** QR decode/encode on top of ZXing core only. No network, no ML model. */
object QrCodec {

    private fun readerHints(): Map<DecodeHintType, Any> {
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
        hints[DecodeHintType.TRY_HARDER] = true
        hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(BarcodeFormat.QR_CODE)
        return hints
    }

    private fun tryDecode(reader: QRCodeReader, source: LuminanceSource, hints: Map<DecodeHintType, Any>): String? {
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: Exception) {
            null // NotFound / Checksum / Format: simply no code in this frame
        } finally {
            reader.reset()
        }
    }

    /**
     * Decodes camera frames. One instance per camera thread: it owns a reusable luminance buffer so
     * scanning does not allocate ~1 MB per frame, and it also tries colour-inverted codes now and then.
     */
    class FrameDecoder {
        private val reader = QRCodeReader()
        private val hints = readerHints()
        private var buffer = ByteArray(0)
        private var frames = 0

        /** Decode one YUV_420_888 frame. Returns the text, or null when there is no code in it. */
        fun decode(image: Image): String? {
            val plane = image.planes[0]
            val width = image.width
            val height = image.height
            val rowStride = plane.rowStride
            val src = plane.buffer
            if (buffer.size != width * height) buffer = ByteArray(width * height)
            val out = buffer
            // Y plane has pixelStride 1. Copy row by row so a padded rowStride never skews the image.
            for (row in 0 until height) {
                val pos = row * rowStride
                if (pos + width > src.limit()) return null
                src.position(pos)
                src.get(out, row * width, width)
            }
            val source = PlanarYUVLuminanceSource(out, width, height, 0, 0, width, height, false)
            tryDecode(reader, source, hints)?.let { return it }
            // Light-on-dark codes: try the inverted image on every 3rd frame to keep CPU low.
            if (++frames % 3 == 0) return tryDecode(reader, source.invert(), hints)
            return null
        }
    }

    /** Decode a QR code from a still image (e.g. picked from the gallery), also trying the inverted image. */
    fun decodeBitmap(bmp: Bitmap): String? {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val reader = QRCodeReader()
        val hints = readerHints()
        return tryDecode(reader, source, hints) ?: tryDecode(reader, source.invert(), hints)
    }

    /** Encode text as a black-on-white QR bitmap with a proper quiet zone. Null when the text is too long. */
    fun encode(text: String, sizePx: Int): Bitmap? {
        return try {
            val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java)
            hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
            hints[EncodeHintType.MARGIN] = 4
            hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                val off = y * w
                for (x in 0 until w) pixels[off + x] = if (matrix.get(x, y)) -0x1000000 else -0x1
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
