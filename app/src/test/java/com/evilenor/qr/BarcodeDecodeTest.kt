// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarcodeDecodeTest {

    private class Img(val w: Int, val h: Int, val pixels: IntArray)

    /** Draw a bit matrix as black on white with a white border, optionally turned 90 degrees. */
    private fun render(m: BitMatrix, pad: Int = 30, turned: Boolean = false): Img {
        val mw = if (turned) m.height else m.width
        val mh = if (turned) m.width else m.height
        val w = mw + pad * 2
        val h = mh + pad * 2
        val px = IntArray(w * h) { -0x1 }
        for (y in 0 until mh) for (x in 0 until mw) {
            val on = if (turned) m.get(y, x) else m.get(x, y)
            if (on) px[(y + pad) * w + (x + pad)] = -0x1000000
        }
        return Img(w, h, px)
    }

    private fun write(format: BarcodeFormat, text: String, w: Int, h: Int) =
        MultiFormatWriter().encode(text, format, w, h)

    private fun decode(img: Img) = QrCodec.decodePixels(img.w, img.h, img.pixels)

    @Test
    fun readsEan13() {
        assertEquals("5901234123457", decode(render(write(BarcodeFormat.EAN_13, "5901234123457", 380, 160))))
    }

    @Test
    fun readsUpcAAndEan8() {
        assertEquals("036000291452", decode(render(write(BarcodeFormat.UPC_A, "036000291452", 380, 160))))
        assertEquals("96385074", decode(render(write(BarcodeFormat.EAN_8, "96385074", 300, 140))))
    }

    @Test
    fun readsCode128AndCode39() {
        assertEquals("LiteQR-2026", decode(render(write(BarcodeFormat.CODE_128, "LiteQR-2026", 500, 160))))
        assertEquals("LITEQR", decode(render(write(BarcodeFormat.CODE_39, "LITEQR", 500, 160))))
    }

    @Test
    fun readsQrDataMatrixAndAztec() {
        assertEquals("https://example.com/a", decode(render(write(BarcodeFormat.QR_CODE, "https://example.com/a", 300, 300))))
        assertEquals("LiteQR", decode(render(write(BarcodeFormat.DATA_MATRIX, "LiteQR", 200, 200))))
        assertEquals("LiteQR", decode(render(write(BarcodeFormat.AZTEC, "LiteQR", 200, 200))))
    }

    @Test
    fun readsBarcodeTurnedNinetyDegrees() {
        // A horizontal barcode in a portrait phone shows up vertical in the camera frame.
        val img = render(write(BarcodeFormat.EAN_13, "5901234123457", 380, 160), turned = true)
        assertEquals("5901234123457", decode(img))
    }

    @Test
    fun cameraFrameDecoderFindsTurnedBarcodeWithinAFewFrames() {
        val img = render(write(BarcodeFormat.EAN_13, "5901234123457", 380, 160), pad = 60, turned = true)
        val luma = ByteArray(img.w * img.h) { i -> (img.pixels[i] and 0xFF).toByte() }
        val decoder = QrCodec.FrameDecoder()
        var found: String? = null
        for (i in 0 until 6) {
            found = decoder.decodeLuma(luma, img.w, img.h)
            if (found != null) break
        }
        assertEquals("5901234123457", found)
    }

    @Test
    fun cameraFrameDecoderReadsLightOnDarkQr() {
        val m = write(BarcodeFormat.QR_CODE, "hello", 280, 280)
        val img = render(m, pad = 40)
        val luma = ByteArray(img.w * img.h) { i -> (255 - (img.pixels[i] and 0xFF)).toByte() }
        val decoder = QrCodec.FrameDecoder()
        var found: String? = null
        for (i in 0 until 6) {
            found = decoder.decodeLuma(luma, img.w, img.h)
            if (found != null) break
        }
        assertEquals("hello", found)
    }

    @Test
    fun gtinChecksumAndKind() {
        assertTrue(QrPayloads.isGtin("5901234123457"))
        assertTrue(QrPayloads.isGtin("036000291452"))
        assertTrue(QrPayloads.isGtin("96385074"))
        assertFalse(QrPayloads.isGtin("5901234123458"))
        assertFalse(QrPayloads.isGtin("12345"))
        assertFalse(QrPayloads.isGtin("59012341234ab"))
        assertEquals(QrPayloads.KIND_PRODUCT, QrPayloads.kindOf("5901234123457"))
        assertEquals(QrPayloads.KIND_TEXT, QrPayloads.kindOf("5901234123458"))
        assertNotNull(QrPayloads.kindOf("hello"))
    }
}
