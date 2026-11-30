// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

/**
 * How a camera frame sits on the screen. A frame is the sensor's picture; a phone held upright shows it turned
 * by the sensor orientation, scaled to fill the screen and cropped at the sides. "Upright" pixels are the turned
 * picture. Pure maths, so it is unit-tested without a device.
 */
class ScanGeometry(
    private val orientation: Int,
    private val frameW: Int,
    private val frameH: Int,
    private val viewW: Float,
    private val viewH: Float
) {
    private val rotated = orientation % 180 != 0
    val uprightW: Int = if (rotated) frameH else frameW
    val uprightH: Int = if (rotated) frameW else frameH

    /** Scale from upright pixels to view pixels (the picture fills the view, so the larger ratio wins). */
    val scale: Float = if (viewW > 0f && viewH > 0f) maxOf(viewW / uprightW, viewH / uprightH) else 1f

    /** Frame pixel to upright pixel, written to out[0], out[1]. */
    fun toUpright(fx: Float, fy: Float, out: FloatArray) {
        when (orientation) {
            90 -> { out[0] = frameH - fy; out[1] = fx }
            270 -> { out[0] = fy; out[1] = frameW - fx }
            180 -> { out[0] = frameW - fx; out[1] = frameH - fy }
            else -> { out[0] = fx; out[1] = fy }
        }
    }

    fun fromUpright(ux: Float, uy: Float, out: FloatArray) {
        when (orientation) {
            90 -> { out[0] = uy; out[1] = frameH - ux }
            270 -> { out[0] = frameW - uy; out[1] = ux }
            180 -> { out[0] = frameW - ux; out[1] = frameH - uy }
            else -> { out[0] = ux; out[1] = uy }
        }
    }

    /** Frame pixel to view pixel. */
    fun frameToView(fx: Float, fy: Float, out: FloatArray) {
        toUpright(fx, fy, out)
        out[0] = (out[0] - uprightW / 2f) * scale + viewW / 2f
        out[1] = (out[1] - uprightH / 2f) * scale + viewH / 2f
    }

    /** View pixel to frame pixel. */
    fun viewToFrame(vx: Float, vy: Float, out: FloatArray) {
        val ux = (vx - viewW / 2f) / scale + uprightW / 2f
        val uy = (vy - viewH / 2f) / scale + uprightH / 2f
        fromUpright(ux, uy, out)
    }

    /** The part of the frame that is visible on screen: left, top, width, height in frame pixels. */
    fun visibleCrop(): IntArray {
        if (viewW <= 0f || viewH <= 0f) return intArrayOf(0, 0, frameW, frameH)
        val uw = minOf(uprightW.toFloat(), viewW / scale)
        val uh = minOf(uprightH.toFloat(), viewH / scale)
        val x0 = (uprightW - uw) / 2f
        val y0 = (uprightH - uh) / 2f
        val a = FloatArray(2)
        val b = FloatArray(2)
        fromUpright(x0, y0, a)
        fromUpright(x0 + uw, y0 + uh, b)
        val l = minOf(a[0], b[0]).toInt().coerceIn(0, frameW - 1)
        val t = minOf(a[1], b[1]).toInt().coerceIn(0, frameH - 1)
        val r = maxOf(a[0], b[0]).toInt().coerceIn(l + 1, frameW)
        val bt = maxOf(a[1], b[1]).toInt().coerceIn(t + 1, frameH)
        return intArrayOf(l, t, r - l, bt - t)
    }

    /** A box in frame pixels (left, top, right, bottom) as the bounding rectangle in view pixels (same order). */
    fun boxToView(box: FloatArray): FloatArray {
        val p = FloatArray(2)
        val out = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until 4) {
            frameToView(if (i % 2 == 0) box[0] else box[2], if (i < 2) box[1] else box[3], p)
            out[0] = minOf(out[0], p[0]); out[2] = maxOf(out[2], p[0])
            out[1] = minOf(out[1], p[1]); out[3] = maxOf(out[3], p[1])
        }
        return out
    }
}
