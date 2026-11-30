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
import com.google.zxing.Result
import com.google.zxing.ResultPoint
import com.google.zxing.aztec.AztecReader
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.datamatrix.DataMatrixReader
import com.google.zxing.oned.MultiFormatOneDReader
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.detector.FinderPattern
import com.google.zxing.qrcode.detector.Detector
import java.util.EnumMap

/**
 * What one camera frame contained.
 * [text] is the decoded content, or null when a QR code was only *located* (found but not readable yet:
 * too small, blurry, tilted). [box] is the code's bounding box as left, top, right, bottom in camera-frame
 * pixels, or null when nothing was located. The camera uses the box to guide the user and to zoom in.
 */
class Scan(val text: String?, val box: FloatArray?)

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

    private fun attempt(reader: Reader, bmp: BinaryBitmap, hints: Map<DecodeHintType, Any>): Result? {
        return try {
            reader.decode(bmp, hints)
        } catch (_: Exception) {
            null // NotFound / Checksum / Format: simply no code in this frame
        } finally {
            reader.reset()
        }
    }

    // ---- locating a code ----

    /** Bounding box of a QR code from its three finder patterns (bottom-left, top-left, top-right). */
    private fun qrBox(bl: ResultPoint, tl: ResultPoint, tr: ResultPoint): FloatArray {
        val brX = tr.x + bl.x - tl.x
        val brY = tr.y + bl.y - tl.y
        val module = (tl as? FinderPattern)?.estimatedModuleSize ?: 0f
        val pad = module * 3.5f // finder centres sit 3.5 modules inside the code's edge
        return floatArrayOf(
            minOf(minOf(bl.x, tl.x), minOf(tr.x, brX)) - pad,
            minOf(minOf(bl.y, tl.y), minOf(tr.y, brY)) - pad,
            maxOf(maxOf(bl.x, tl.x), maxOf(tr.x, brX)) + pad,
            maxOf(maxOf(bl.y, tl.y), maxOf(tr.y, brY)) + pad
        )
    }

    /** Box for a decoded 2D code, null for 1D barcodes (their result points are not a box). */
    private fun boxOf(r: Result): FloatArray? {
        val p = r.resultPoints ?: return null
        return when (r.barcodeFormat) {
            BarcodeFormat.QR_CODE -> if (p.size >= 3) qrBox(p[0], p[1], p[2]) else null
            BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC -> if (p.isNotEmpty()) floatArrayOf(
                p.minOf { it.x }, p.minOf { it.y }, p.maxOf { it.x }, p.maxOf { it.y }
            ) else null
            else -> null
        }
    }

    /** Finds QR finder patterns without decoding, so a small or blurry code can still be tracked. */
    private fun locateQr(bmp: BinaryBitmap, hints: Map<DecodeHintType, Any>): FloatArray? {
        return try {
            val p = Detector(bmp.blackMatrix).detect(hints).points
            if (p.size >= 3) qrBox(p[0], p[1], p[2]) else null
        } catch (_: Exception) {
            null
        }
    }

    private class Hit(val text: String?, val box: FloatArray?)

    /** One set of readers. Readers keep state, so every thread that decodes owns its own engine. */
    private class Engine {
        private val qr = QRCodeReader()
        private val oneD = MultiFormatOneDReader(FAST)
        private val dataMatrix = DataMatrixReader()
        private val aztec = AztecReader()

        /**
         * QR and 1D barcodes. With [deep], Data Matrix and Aztec too. With [locate], a QR code that could not
         * be decoded is still located (result has a box but no text).
         */
        fun read(source: LuminanceSource, hard: Boolean, deep: Boolean, locate: Boolean = false): Hit? {
            val bmp = BinaryBitmap(HybridBinarizer(source))
            val h = if (hard) HARD else FAST
            attempt(qr, bmp, h)?.let { return Hit(it.text, boxOf(it)) }
            val box = if (locate) locateQr(bmp, h) else null
            attempt(oneD, bmp, h)?.let { return Hit(it.text, null) }
            if (deep) {
                attempt(dataMatrix, bmp, h)?.let { return Hit(it.text, boxOf(it)) }
                attempt(aztec, bmp, h)?.let { return Hit(it.text, boxOf(it)) }
            }
            return if (box != null) Hit(null, box) else null
        }

        fun readOneD(source: LuminanceSource, hard: Boolean): String? {
            val bmp = BinaryBitmap(HybridBinarizer(source))
            return attempt(oneD, bmp, if (hard) HARD else FAST)?.text
        }
    }

    /**
     * Turns a [cw] x [ch] window of a luminance image (row length [stride], window at [left],[top]) 90 degrees
     * into [dst]: a barcode held horizontally in portrait is vertical in the camera frame.
     */
    private fun rotate90(src: ByteArray, stride: Int, left: Int, top: Int, cw: Int, ch: Int, dst: ByteArray) {
        for (y in 0 until ch) {
            val base = (top + y) * stride + left
            val col = ch - 1 - y
            for (x in 0 until cw) dst[x * ch + col] = src[base + x]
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

        /**
         * Decode the window ([left], [top], [cw], [ch]) of one YUV_420_888 frame (normally the part of the
         * frame that is visible on screen). The returned box is in full-frame pixels.
         */
        fun decode(image: Image, left: Int, top: Int, cw: Int, ch: Int): Scan? {
            val plane = image.planes[0]
            val rowStride = plane.rowStride
            val src = plane.buffer
            val width = image.width
            val height = image.height
            val l = left.coerceIn(0, width - 1)
            val t = top.coerceIn(0, height - 1)
            val w = cw.coerceIn(1, width - l)
            val h = ch.coerceIn(1, height - t)
            if (luma.size != w * h) luma = ByteArray(w * h)
            val out = luma
            // Y plane has pixelStride 1. Copy only the window, row by row, so a padded rowStride never skews it.
            for (row in 0 until h) {
                val pos = (t + row) * rowStride + l
                if (pos + w > src.limit()) return null
                src.position(pos)
                src.get(out, row * w, w)
            }
            val s = decodeLuma(out, w, h) ?: return null
            val b = s.box
            if (b != null) {
                b[0] += l; b[2] += l
                b[1] += t; b[3] += t
            }
            return s
        }

        /** Decode a luminance image (also used directly by unit tests). Box is relative to that image. */
        fun decodeLuma(y: ByteArray, width: Int, height: Int): Scan? {
            val t0 = System.nanoTime()
            try {
                val n = frames++
                val source = PlanarYUVLuminanceSource(y, width, height, 0, 0, width, height, false)
                var box: FloatArray? = null

                engine.read(source, hard = false, deep = false, locate = true)?.let {
                    if (it.text != null) return Scan(it.text, it.box)
                    box = it.box
                }
                if (n % 2 == 0) {
                    if (turned.size != y.size) turned = ByteArray(y.size)
                    rotate90(y, width, 0, 0, width, height, turned)
                    val rotated = PlanarYUVLuminanceSource(turned, height, width, 0, 0, height, width, false)
                    engine.readOneD(rotated, hard = true)?.let { return Scan(it, null) }
                }
                if (n % 3 == 0) {
                    engine.read(source.invert(), hard = false, deep = false)?.let { if (it.text != null) return Scan(it.text, it.box) }
                }
                if (n % 3 == 1) {
                    engine.read(source, hard = true, deep = true, locate = box == null)?.let {
                        if (it.text != null) return Scan(it.text, it.box)
                        if (box == null) box = it.box
                    }
                }
                return if (box != null) Scan(null, box) else null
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
        engine.read(source, hard = true, deep = true)?.text?.let { return it }
        engine.read(source.invert(), hard = true, deep = true)?.text?.let { return it }
        val luma = source.matrix
        val turned = ByteArray(luma.size)
        rotate90(luma, w, 0, 0, w, h, turned)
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
