// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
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
            found = decoder.decodeLuma(luma, img.w, img.h)?.text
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
            found = decoder.decodeLuma(luma, img.w, img.h)?.text
            if (found != null) break
        }
        assertEquals("hello", found)
    }

    /** A 3x3 box blur over luma, as a stand-in for a slightly out-of-focus camera frame. */
    private fun blur(luma: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(luma.size)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0
            var n = 0
            for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx
                val yy = y + dy
                if (xx in 0 until w && yy in 0 until h) {
                    sum += luma[yy * w + xx].toInt() and 0xFF
                    n++
                }
            }
            out[y * w + x] = (sum / n).toByte()
        }
        return out
    }

    @Test
    fun cameraFrameDecoderReadsSmallBlurryInvertedQr() {
        // Dense, small, blurred and light-on-dark: the fast inverted pass cannot read it,
        // only the inverted TRY_HARDER pass can. Without that combination this never decodes.
        val m = write(BarcodeFormat.QR_CODE, "https://example.com/some/longer/address?x=1234567890", 160, 160)
        val img = render(m, pad = 20)
        val inverted = ByteArray(img.w * img.h) { i -> (255 - (img.pixels[i] and 0xFF)).toByte() }
        val blurred = blur(inverted, img.w, img.h)
        val decoder = QrCodec.FrameDecoder()
        var found: String? = null
        for (i in 0 until 9) {
            found = decoder.decodeLuma(blurred, img.w, img.h)?.text
            if (found != null) break
        }
        assertEquals("https://example.com/some/longer/address?x=1234567890", found)
    }

    @Test
    fun persianQrRoundTrips() {
        val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")
        val m = MultiFormatWriter().encode("سلام دنیا", BarcodeFormat.QR_CODE, 300, 300, hints)
        assertEquals("سلام دنیا", decode(render(m)))
    }

    @Test
    fun latin1QrRoundTrips() {
        // A legacy ISO-8859-1 code carries no ECI segment (no charset hint at write time):
        // its bytes must survive the decode instead of turning into replacement characters.
        val m = MultiFormatWriter().encode("café naïve", BarcodeFormat.QR_CODE, 300, 300)
        assertEquals("café naïve", decode(render(m)))
    }

    @Test
    fun oneDBarcodeReportsItsBox() {
        val img = render(write(BarcodeFormat.CODE_128, "LiteQR-2026", 500, 160), pad = 60)
        val s = QrCodec.FrameDecoder().decodeLuma(lumaOf(img), img.w, img.h)!!
        assertEquals("LiteQR-2026", s.text)
        val box = s.box!!
        // The barcode spans most of the image width; the box is the row, widened across its short axis.
        assertTrue("width ${box[2] - box[0]}", box[2] - box[0] > 300f)
        assertTrue("height ${box[3] - box[1]}", box[3] - box[1] > 10f)
        assertTrue("box is wider than tall", box[2] - box[0] > box[3] - box[1])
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

    private fun lumaOf(img: Img) = ByteArray(img.w * img.h) { i -> (img.pixels[i] and 0xFF).toByte() }

    /** Paints a white square over the middle of a QR so it cannot be decoded, but its three finder patterns stay. */
    private fun damaged(): Img {
        val m = write(BarcodeFormat.QR_CODE, "https://example.com/some/longer/address?x=1234567890", 300, 300)
        val img = render(m, pad = 100)
        val from = 100 + 88
        val to = 100 + 300 - 88
        for (y in from until to) for (x in from until to) img.pixels[y * img.w + x] = -0x1
        return img
    }

    @Test
    fun locatesAQrCodeThatCannotBeReadYet() {
        val img = damaged()
        val decoder = QrCodec.FrameDecoder()
        var scan: Scan? = null
        for (i in 0 until 3) scan = decoder.decodeLuma(lumaOf(img), img.w, img.h)
        val s = scan!!
        assertEquals(null, s.text)
        val box = s.box!!
        // The code (with its quiet zone) spans 100..400 in both axes, so the code itself is about 130..370.
        assertTrue("left ${box[0]}", box[0] in 105f..155f)
        assertTrue("top ${box[1]}", box[1] in 105f..155f)
        assertTrue("right ${box[2]}", box[2] in 345f..395f)
        assertTrue("bottom ${box[3]}", box[3] in 345f..395f)
    }

    @Test
    fun readableCodeReportsItsBoxToo() {
        val img = render(write(BarcodeFormat.QR_CODE, "hello", 260, 260), pad = 150)
        val s = QrCodec.FrameDecoder().decodeLuma(lumaOf(img), img.w, img.h)!!
        assertEquals("hello", s.text)
        val box = s.box!!
        assertTrue("left ${box[0]}", box[0] in 170f..215f)
        assertTrue("right ${box[2]}", box[2] in 355f..400f)
    }

    @Test
    fun emptyFrameFindsNothing() {
        val d = QrCodec.FrameDecoder()
        val luma = ByteArray(640 * 480) { -1 }
        for (i in 0 until 4) assertEquals(null, d.decodeLuma(luma, 640, 480))
    }
}
