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
import com.google.zxing.Reader
import com.google.zxing.aztec.AztecReader
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.DataMatrixReader
import com.google.zxing.oned.MultiFormatOneDReader
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.EnumMap

/**
 * QR + common barcode decode and QR encode on top of ZXing core only. No network, no ML model.
 *
 * Readers are used one by one (not through MultiFormatReader) on purpose: that way R8 drops the PDF417
 * and MaxiCode readers and the APK stays tiny.
 */
object QrCodec {

    private val FORMATS = listOf(
        BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC,
        BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E,
        BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.ITF, BarcodeFormat.CODABAR
    )

    private fun hints(hard: Boolean): Map<DecodeHintType, Any> {
        val h = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
        h[DecodeHintType.POSSIBLE_FORMATS] = FORMATS
        if (hard) h[DecodeHintType.TRY_HARDER] = true
        return h
    }

    private val FAST = hints(false)
    private val HARD = hints(true)

    private fun attempt(reader: Reader, bmp: BinaryBitmap, hints: Map<DecodeHintType, Any>): String? {
        return try {
            reader.decode(bmp, hints).text
        } catch (_: Exception) {
            null // NotFound / Checksum / Format: simply no code in this frame
        } finally {
            reader.reset()
        }
    }

    /** One set of readers. Readers keep state, so every thread that decodes owns its own engine. */
    private class Engine {
        private val qr = QRCodeReader()
        private val oneD = MultiFormatOneDReader(FAST)
        private val dataMatrix = DataMatrixReader()
        private val aztec = AztecReader()

        /** QR and 1D barcodes. With [deep], Data Matrix and Aztec too. */
        fun read(source: LuminanceSource, hard: Boolean, deep: Boolean): String? {
            val bmp = BinaryBitmap(HybridBinarizer(source))
            val h = if (hard) HARD else FAST
            attempt(qr, bmp, h)?.let { return it }
            attempt(oneD, bmp, h)?.let { return it }
            if (deep) {
                attempt(dataMatrix, bmp, h)?.let { return it }
                attempt(aztec, bmp, h)?.let { return it }
            }
            return null
        }

        fun readOneD(source: LuminanceSource, hard: Boolean): String? {
            val bmp = BinaryBitmap(HybridBinarizer(source))
            return attempt(oneD, bmp, if (hard) HARD else FAST)
        }
    }

    /** Turns the luminance image 90 degrees: a barcode held horizontally in portrait is vertical in the camera frame. */
    private fun rotate90(src: ByteArray, w: Int, h: Int, dst: ByteArray) {
        for (y in 0 until h) {
            val base = y * w
            val col = h - 1 - y
            for (x in 0 until w) dst[x * h + col] = src[base + x]
        }
    }

    /**
     * Decodes camera frames. One instance per camera thread: it owns reusable buffers so scanning does not
     * allocate ~1 MB per frame. To stay light on modest phones, every frame gets only a cheap pass and the
     * heavier passes (rotated barcode, inverted code, "try harder") are spread over the following frames.
     */
    class FrameDecoder {
        private val engine = Engine()
        private var luma = ByteArray(0)
        private var turned = ByteArray(0)
        private var frames = 0

        /** How long the last decode took; the camera uses it to back off on slow phones. */
        @Volatile var lastMs = 0L
            private set

        /** Decode one YUV_420_888 frame. Returns the text, or null when there is no code in it. */
        fun decode(image: Image): String? {
            val plane = image.planes[0]
            val width = image.width
            val height = image.height
            val rowStride = plane.rowStride
            val src = plane.buffer
            if (luma.size != width * height) luma = ByteArray(width * height)
            val out = luma
            // Y plane has pixelStride 1. Copy row by row so a padded rowStride never skews the image.
            for (row in 0 until height) {
                val pos = row * rowStride
                if (pos + width > src.limit()) return null
                src.position(pos)
                src.get(out, row * width, width)
            }
            return decodeLuma(out, width, height)
        }

        /** Decode a luminance image (also used directly by unit tests). */
        fun decodeLuma(y: ByteArray, width: Int, height: Int): String? {
            val t0 = System.nanoTime()
            try {
                val n = frames++
                val source = PlanarYUVLuminanceSource(y, width, height, 0, 0, width, height, false)
                engine.read(source, hard = false, deep = false)?.let { return it }
                if (n % 2 == 0) {
                    if (turned.size != y.size) turned = ByteArray(y.size)
                    rotate90(y, width, height, turned)
                    val rotated = PlanarYUVLuminanceSource(turned, height, width, 0, 0, height, width, false)
                    engine.readOneD(rotated, hard = true)?.let { return it }
                }
                if (n % 3 == 0) engine.read(source.invert(), hard = false, deep = false)?.let { return it }
                if (n % 3 == 1) engine.read(source, hard = true, deep = true)?.let { return it }
                return null
            } finally {
                lastMs = (System.nanoTime() - t0) / 1_000_000L
            }
        }
    }

    /** Decode a QR code or barcode from a still image (e.g. picked from the gallery). */
    fun decodeBitmap(bmp: Bitmap): String? {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        return decodePixels(w, h, pixels)
    }

    /** Pure-Kotlin still-image decode on ARGB pixels. Tries normal, inverted and turned-90-degrees images. */
    fun decodePixels(w: Int, h: Int, pixels: IntArray): String? {
        val engine = Engine()
        val source = RGBLuminanceSource(w, h, pixels)
        engine.read(source, hard = true, deep = true)?.let { return it }
        engine.read(source.invert(), hard = true, deep = true)?.let { return it }
        val luma = source.matrix
        val turned = ByteArray(luma.size)
        rotate90(luma, w, h, turned)
        val rotated = PlanarYUVLuminanceSource(turned, h, w, 0, 0, h, w, false)
        return engine.readOneD(rotated, hard = true)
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
