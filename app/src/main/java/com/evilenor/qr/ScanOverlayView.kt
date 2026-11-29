// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Dims everything outside a centred square and draws the four corner brackets of the scan frame. */
class ScanOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private val frameSize = 260f * d
    private val radius = 22f * d
    private val arm = 34f * d

    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88000000.toInt() }
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4f * d
        strokeCap = Paint.Cap.ROUND
    }
    private val hole = Path()
    private val brackets = Path()
    private val frame = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val s = minOf(frameSize, w * 0.8f)
        frame.set((w - s) / 2f, (h - s) / 2f, (w + s) / 2f, (h + s) / 2f)
        hole.reset()
        hole.fillType = Path.FillType.EVEN_ODD
        hole.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
        hole.addRoundRect(frame, radius, radius, Path.Direction.CW)

        brackets.reset()
        val l = frame.left; val t = frame.top; val r = frame.right; val b = frame.bottom
        val rr = radius
        // top-left
        brackets.moveTo(l, t + arm); brackets.lineTo(l, t + rr); brackets.quadTo(l, t, l + rr, t); brackets.lineTo(l + arm, t)
        // top-right
        brackets.moveTo(r - arm, t); brackets.lineTo(r - rr, t); brackets.quadTo(r, t, r, t + rr); brackets.lineTo(r, t + arm)
        // bottom-right
        brackets.moveTo(r, b - arm); brackets.lineTo(r, b - rr); brackets.quadTo(r, b, r - rr, b); brackets.lineTo(r - arm, b)
        // bottom-left
        brackets.moveTo(l + arm, b); brackets.lineTo(l + rr, b); brackets.quadTo(l, b, l, b - rr); brackets.lineTo(l, b - arm)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(hole, dim)
        canvas.drawPath(brackets, corner)
    }

    /** Bottom edge of the scan frame in this view's coordinates (used to place the hint text). */
    fun frameBottom(): Float = frame.bottom
}
