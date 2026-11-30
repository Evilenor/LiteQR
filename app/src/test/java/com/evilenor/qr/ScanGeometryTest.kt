// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanGeometryTest {

    @Test
    fun visibleCropIsTheCentreOfTheFrameForATallScreen() {
        // 16:9 sensor frame on a 20:9 phone: the sides of the picture are cropped on screen.
        val g = ScanGeometry(90, 1280, 720, 1080f, 2400f)
        assertArrayEquals(intArrayOf(0, 72, 1280, 576), g.visibleCrop())
    }

    @Test
    fun cropIsWholeFrameWhenShapesMatch() {
        val g = ScanGeometry(90, 1280, 720, 720f, 1280f)
        assertArrayEquals(intArrayOf(0, 0, 1280, 720), g.visibleCrop())
    }

    @Test
    fun frameCentreIsViewCentre() {
        for (o in intArrayOf(0, 90, 180, 270)) {
            val g = ScanGeometry(o, 1280, 720, 1080f, 2400f)
            val p = FloatArray(2)
            g.frameToView(640f, 360f, p)
            assertEquals("orientation $o x", 540f, p[0], 0.01f)
            assertEquals("orientation $o y", 1200f, p[1], 0.01f)
        }
    }

    @Test
    fun turnsTheFrameClockwiseForOrientation90() {
        // Sensor orientation 90: the frame's top-left corner ends up at the top-right of the upright picture.
        val g = ScanGeometry(90, 1280, 720, 720f, 1280f)
        val p = FloatArray(2)
        g.frameToView(0f, 0f, p)
        assertEquals(720f, p[0], 0.01f)
        assertEquals(0f, p[1], 0.01f)
        g.frameToView(1280f, 0f, p) // frame top-right -> bottom-right
        assertEquals(720f, p[0], 0.01f)
        assertEquals(1280f, p[1], 0.01f)
    }

    @Test
    fun framePointsSurviveTheRoundTrip() {
        for (o in intArrayOf(0, 90, 180, 270)) {
            val g = ScanGeometry(o, 1280, 720, 1080f, 2400f)
            val v = FloatArray(2)
            val back = FloatArray(2)
            for ((fx, fy) in listOf(100f to 50f, 1200f to 700f, 640f to 10f, 5f to 360f)) {
                g.frameToView(fx, fy, v)
                g.viewToFrame(v[0], v[1], back)
                assertEquals("orientation $o fx", fx, back[0], 0.05f)
                assertEquals("orientation $o fy", fy, back[1], 0.05f)
            }
        }
    }

    @Test
    fun everyCornerOfTheCropLandsOnAScreenEdge() {
        for (o in intArrayOf(0, 90, 180, 270)) {
            val g = ScanGeometry(o, 1280, 720, 1080f, 2400f)
            val c = g.visibleCrop()
            val box = floatArrayOf(c[0].toFloat(), c[1].toFloat(), (c[0] + c[2]).toFloat(), (c[1] + c[3]).toFloat())
            val v = g.boxToView(box)
            // The visible part of the frame is exactly the screen (within rounding).
            assertEquals("orientation $o left", 0f, v[0], 3f)
            assertEquals("orientation $o top", 0f, v[1], 3f)
            assertEquals("orientation $o right", 1080f, v[2], 3f)
            assertEquals("orientation $o bottom", 2400f, v[3], 3f)
        }
    }

    @Test
    fun boxMapsToAnOrderedRectangleInsideTheScreen() {
        val g = ScanGeometry(90, 1280, 720, 1080f, 2400f)
        val v = g.boxToView(floatArrayOf(500f, 300f, 700f, 420f))
        assertTrue(v[0] < v[2] && v[1] < v[3])
        // 200 x 120 frame pixels at scale 1.875, turned: about 225 wide and 375 tall on screen.
        assertEquals(225f, v[2] - v[0], 1f)
        assertEquals(375f, v[3] - v[1], 1f)
    }
}
