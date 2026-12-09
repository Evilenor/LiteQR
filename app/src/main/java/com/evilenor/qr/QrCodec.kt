// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.graphics.Bitmap
import android.media.Image
import android.util.Log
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
        // No CHARACTER_SET hint on purpose: ZXing guesses the encoding from the bytes
        // (valid UTF-8 is detected, anything else falls back to ISO-8859-1). Forcing UTF-8
        // here mis-decodes legacy Latin-1 codes that carry no ECI segment ("café" -> "caf�").
        // Codes our own encoder writes carry an ECI 26 segment, so they still decode as UTF-8.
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

    /** Box for a decoded code. 1D barcodes carry two result points along the decoded row: the box is that row, widened across its short axis so the camera can centre on it and zoom. */
    private fun boxOf(r: Result): FloatArray? {
        val p = r.resultPoints ?: return null
        return when (r.barcodeFormat) {
            BarcodeFormat.QR_CODE -> if (p.size >= 3) qrBox(p[0], p[1], p[2]) else null
            BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC -> if (p.isNotEmpty()) floatArrayOf(
                p.minOf { it.x }, p.minOf { it.y }, p.maxOf { it.x }, p.maxOf { it.y }
            ) else null
            else -> if (p.size >= 2) {
                val minX = p.minOf { it.x }
                val maxX = p.maxOf { it.x }
                val minY = p.minOf { it.y }
                val maxY = p.maxOf { it.y }
                val w = maxX - minX
                val h = maxY - minY
                if (w >= h) floatArrayOf(minX, minY - w * 0.125f, maxX, maxY + w * 0.125f)
                else floatArrayOf(minX - h * 0.125f, minY, maxX + h * 0.125f, maxY)
            } else null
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

        fun read(source: LuminanceSource, hard: Boolean, deep: Boolean, locate: Boolean = false): Hit? =
            read(BinaryBitmap(HybridBinarizer(source)), hard, deep, locate)

        /**
         * QR and 1D barcodes. With [deep], Data Matrix and Aztec too. With [locate], a QR code that could not
         * be decoded is still located (result has a box but no text). Pass a shared [bmp] when several
         * passes run on the same image: the black matrix is computed once, not once per pass.
         */
        fun read(bmp: BinaryBitmap, hard: Boolean, deep: Boolean, locate: Boolean = false): Hit? {
            val h = if (hard) HARD else FAST
            attempt(qr, bmp, h)?.let { return Hit(it.text, boxOf(it)) }
            val box = if (locate) locateQr(bmp, h) else null
            attempt(oneD, bmp, h)?.let { return Hit(it.text, boxOf(it)) }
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
        private var inverted = ByteArray(0)
        private var frames = 0
        private var loggedStride = false
        // Last box found by locateQr, so tracking survives the frames locate is skipped on.
        private var locatedBox: FloatArray? = null
        private var locatedFrame = -100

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
            // The Y buffer can be shorter than rowStride * height on some devices: narrow the window
            // instead of failing the whole frame, and say so once instead of failing silently.
            val avail = src.limit() - (t * rowStride + l)
            val w2 = if (avail < w) avail.coerceAtLeast(1) else w
            if (w2 < w && !loggedStride) {
                loggedStride = true
                Log.w("LiteQR", "camera frame window overruns the Y buffer; narrowing the scan window")
            }
            if (luma.size != w2 * h) luma = ByteArray(w2 * h)
            val out = luma
            // Y plane has pixelStride 1. Copy only the window, row by row, so a padded rowStride never skews it.
            for (row in 0 until h) {
                val pos = (t + row) * rowStride + l
                if (pos + w2 > src.limit()) {
                    if (!loggedStride) {
                        loggedStride = true
                        Log.w("LiteQR", "camera frame row overruns the Y buffer; skipping frame")
                    }
                    return null
                }
                src.position(pos)
                src.get(out, row * w2, w2)
            }
            val s = decodeLuma(out, w2, h) ?: return null
            val b = s.box
            if (b != null) {
                // Clamp to the frame: qrBox can overshoot when a finder pattern sits at the edge.
                b[0] = (b[0] + l).coerceIn(0f, width.toFloat())
                b[2] = (b[2] + l).coerceIn(0f, width.toFloat())
                b[1] = (b[1] + t).coerceIn(0f, height.toFloat())
                b[3] = (b[3] + t).coerceIn(0f, height.toFloat())
            }
            return s
        }

        /** Decode a luminance image (also used directly by unit tests). Box is relative to that image. */
        fun decodeLuma(y: ByteArray, width: Int, height: Int): Scan? {
            val t0 = System.nanoTime()
            try {
                val n = frames++
                val source = PlanarYUVLuminanceSource(y, width, height, 0, 0, width, height, false)
                // One binarizer for the normal and hard passes on this frame: the black matrix is
                // computed once, not once per pass.
                val bmp = BinaryBitmap(HybridBinarizer(source))
                var box: FloatArray? = null

                // locateQr (Detector.detect) is the most expensive step: run it at most every
                // second frame and reuse the last box for the frame in between, so a code that
                // is found but not readable yet keeps tracking without paying for a detect
                // on every frame.
                engine.read(bmp, hard = false, deep = false, locate = n % 2 == 0)?.let {
                    if (it.text != null) return Scan(it.text, it.box)
                    if (it.box != null) { box = it.box; locatedBox = it.box; locatedFrame = n }
                }
                if (n % 2 == 0) {
                    if (turned.size != y.size) turned = ByteArray(y.size)
                    rotate90(y, width, 0, 0, width, height, turned)
                    val rotated = PlanarYUVLuminanceSource(turned, height, width, 0, 0, height, width, false)
                    engine.readOneD(rotated, hard = true)?.let { return Scan(it, null) }
                }
                if (n % 3 == 0) {
                    // Inverted codes get the hard pass too: a small, blurry light-on-dark QR needs both.
                    // Invert into a reused buffer: source.invert() allocates a full-frame copy.
                    if (inverted.size != y.size) inverted = ByteArray(y.size)
                    for (i in y.indices) inverted[i] = (255 - (y[i].toInt() and 0xFF)).toByte()
                    val inv = PlanarYUVLuminanceSource(inverted, width, height, 0, 0, width, height, false)
                    engine.read(inv, hard = true, deep = false, locate = box == null)?.let {
                        if (it.text != null) return Scan(it.text, it.box)
                        if (box == null && it.box != null) { box = it.box; locatedBox = it.box; locatedFrame = n }
                    }
                }
                if (n % 3 == 1) {
                    engine.read(bmp, hard = true, deep = true, locate = false)?.let {
                        if (it.text != null) return Scan(it.text, it.box)
                        if (box == null) box = it.box
                    }
                }
                if (box == null && n - locatedFrame <= 1) box = locatedBox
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
        engine.readOneD(rotated, hard = true)?.let { return it }
        // An inverted 1D barcode photographed at 90 degrees matches none of the attempts above.
        return engine.readOneD(rotated.invert(), hard = true)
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
