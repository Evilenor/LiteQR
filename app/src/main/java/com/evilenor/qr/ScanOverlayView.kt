// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * The scan frame. It has no fixed size: at rest it is a comfortable square sized from the screen, and when a
 * QR code is in view it glides onto that code, whatever its size or position. Corners are white while
 * searching, blue while a code is locked and green once it has been read.
 */
class ScanOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Mode { IDLE, LOCKED, FOUND }

    private val d = resources.displayMetrics.density

    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88000000.toInt() }
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4f * d
        strokeCap = Paint.Cap.ROUND
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * d
    }
    private val hole = Path()
    private val brackets = Path()

    private val home = RectF()      // the resting frame
    private val target = RectF()    // where the frame is heading
    private val cur = RectF()       // where it is drawn now
    private var mode = Mode.IDLE

    private var pulseX = 0f
    private var pulseY = 0f
    private var pulseStart = 0L

    private val back = Runnable { settle(Mode.IDLE, home) }
    private val tick = Runnable { stepFrame() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val s = (minOf(w, h) * 0.68f).coerceIn(180f * d, 340f * d).coerceAtMost(w * 0.86f)
        home.set((w - s) / 2f, (h - s) / 2f, (w + s) / 2f, (h + s) / 2f)
        if (mode == Mode.IDLE) {
            target.set(home)
            cur.set(home)
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(back)
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    /**
     * A QR code is in view: [box] is its outline in this view's pixels, or null when it left. The frame
     * follows the code and falls back to its resting place a moment after the code is gone.
     */
    fun track(box: RectF?) {
        if (mode == Mode.FOUND) return
        removeCallbacks(back)
        if (box == null) {
            post(back)
            return
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val longest = maxOf(box.width(), box.height())
        // In a tiny window (split-screen) the upper bound can fall below the lower one,
        // and coerceIn throws; clamp the bounds so the range is always valid.
        val side = (longest * 1.28f).coerceIn(110f * d, maxOf(110f * d, minOf(w, h) - 16f * d))
        val half = side / 2f
        val cxm = box.centerX().coerceIn(minOf(half + 8f * d, w - half - 8f * d), maxOf(half + 8f * d, w - half - 8f * d))
        val cym = box.centerY().coerceIn(minOf(half + 8f * d, h - half - 8f * d), maxOf(half + 8f * d, h - half - 8f * d))
        mode = Mode.LOCKED
        target.set(cxm - half, cym - half, cxm + half, cym + half)
        startAnimation()
        postDelayed(back, 1000)
    }

    /** The code was read: hold the frame on it in green. */
    fun found() {
        removeCallbacks(back)
        mode = Mode.FOUND
        startAnimation()
    }

    /** Back to searching (used when scanning resumes). */
    fun reset() {
        removeCallbacks(back)
        settle(Mode.IDLE, home)
    }

    /** A short ring where the user tapped to focus. */
    fun pulse(x: Float, y: Float) {
        pulseX = x
        pulseY = y
        pulseStart = SystemClock.uptimeMillis()
        startAnimation()
    }

    /** Bottom edge of the resting scan frame in this view's coordinates (used to place the hint text). */
    fun frameBottom(): Float = home.bottom

    private fun settle(m: Mode, to: RectF) {
        mode = m
        target.set(to)
        startAnimation()
    }

    private fun startAnimation() {
        removeCallbacks(tick)
        postOnAnimation(tick)
    }

    private fun stepFrame() {
        var busy = false
        fun step(from: Float, to: Float): Float {
            val dv = to - from
            return if (Math.abs(dv) < 0.5f) { to } else { busy = true; from + dv * 0.28f }
        }
        cur.set(step(cur.left, target.left), step(cur.top, target.top), step(cur.right, target.right), step(cur.bottom, target.bottom))
        if (pulseStart != 0L && SystemClock.uptimeMillis() - pulseStart < PULSE_MS) busy = true
        invalidate()
        if (busy) postOnAnimation(tick)
    }

    override fun onDraw(canvas: Canvas) {
        if (cur.isEmpty) return
        val radius = minOf(22f * d, cur.width() * 0.14f)
        val arm = minOf(34f * d, cur.width() * 0.28f)

        hole.reset()
        hole.fillType = Path.FillType.EVEN_ODD
        hole.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        hole.addRoundRect(cur, radius, radius, Path.Direction.CW)
        canvas.drawPath(hole, dim)

        val l = cur.left; val t = cur.top; val r = cur.right; val b = cur.bottom
        val rr = radius
        brackets.reset()
        brackets.moveTo(l, t + arm); brackets.lineTo(l, t + rr); brackets.quadTo(l, t, l + rr, t); brackets.lineTo(l + arm, t)
        brackets.moveTo(r - arm, t); brackets.lineTo(r - rr, t); brackets.quadTo(r, t, r, t + rr); brackets.lineTo(r, t + arm)
        brackets.moveTo(r, b - arm); brackets.lineTo(r, b - rr); brackets.quadTo(r, b, r - rr, b); brackets.lineTo(r - arm, b)
        brackets.moveTo(l + arm, b); brackets.lineTo(l + rr, b); brackets.quadTo(l, b, l, b - rr); brackets.lineTo(l, b - arm)
        corner.color = when (mode) {
            Mode.IDLE -> WHITE
            Mode.LOCKED -> BLUE
            Mode.FOUND -> GREEN
        }
        canvas.drawPath(brackets, corner)

        if (pulseStart != 0L) {
            val p = (SystemClock.uptimeMillis() - pulseStart).toFloat() / PULSE_MS
            if (p in 0f..1f) {
                ring.alpha = ((1f - p) * 220).toInt()
                canvas.drawCircle(pulseX, pulseY, (20f + 26f * p) * d, ring)
            }
        }
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLUE = 0xFF4C8DF6.toInt()
        const val GREEN = 0xFF3DDC84.toInt()
        const val PULSE_MS = 420L
    }
}
