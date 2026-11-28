// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.graphics.Bitmap
import android.media.Image
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.nio.ByteBuffer
import java.util.EnumMap

/** QR decode/encode on top of ZXing core only. No network, no ML model. */
object QrCodec {

    /** Decode one YUV_420_888 camera frame. Returns the text, or null when no code is in frame. */
    fun decodeYuv(image: Image): String? {
        val width = image.width
        val height = image.height
        val yPlane = image.planes[0]
        val yBuf: ByteBuffer = yPlane.buffer
        val y = ByteArray(yBuf.remaining())
        yBuf.get(y)
        // The camera may crop the frame; PlanarYUVLuminanceSource handles row stride via the
        // full-frame buffer only when stride == width. Most back cameras report stride == width
        // for the Y plane at the sizes we request; fall back to a centre crop otherwise.
        val rowStride = yPlane.rowStride
        val data: ByteArray
        val w: Int
        val h: Int
        if (rowStride == width) {
            data = y; w = width; h = height
        } else {
            // Copy the centre square, honouring the real stride.
            val size = minOf(width, height)
            val left = (width - size) / 2
            val top = (height - size) / 2
            val out = ByteArray(size * size)
            for (row in 0 until size) {
                val srcPos = (top + row) * rowStride + left
                val len = minOf(size, y.size - srcPos)
                if (len <= 0) break
                System.arraycopy(y, srcPos, out, row * size, len)
            }
            data = out; w = size; h = size
        }
        return try {
            val source = com.google.zxing.PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
            hints[DecodeHintType.TRY_HARDER] = true
            hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(BarcodeFormat.QR_CODE)
            MultiFormatReader().apply { setHints(hints) }.decode(bitmap).text
        } catch (_: Exception) {
            null
        }
    }

    /** Decode a QR code from a still image (e.g. picked from the gallery). */
    fun decodeBitmap(bmp: Bitmap): String? {
        return try {
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            val source = RGBLuminanceSource(w, h, pixels)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
            hints[DecodeHintType.TRY_HARDER] = true
            hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(BarcodeFormat.QR_CODE)
            MultiFormatReader().apply { setHints(hints) }.decode(bitmap).text
        } catch (_: Exception) {
            null
        }
    }

    /** Encode text as a black-on-white QR bitmap. White border included (quiet zone). */
    fun encode(text: String, sizePx: Int): Bitmap? {
        return try {
            val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java)
            hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
            hints[EncodeHintType.MARGIN] = 2
            hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                for (x in 0 until sizePx) {
                    pixels[y * sizePx + x] = if (matrix.get(x, y)) -0x1000000 else -0x1
                }
            }
            bmp.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            bmp
        } catch (_: Exception) {
            null
        }
    }
}
