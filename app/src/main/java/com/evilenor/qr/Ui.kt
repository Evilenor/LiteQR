// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.widget.Toast

/** Small UI helpers shared by the screens. */
object Ui {

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun toast(ctx: Context, res: Int) = Toast.makeText(ctx, res, Toast.LENGTH_SHORT).show()

    fun toast(ctx: Context, text: String) = Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()

    /** Lets the layout draw behind the status and navigation bars (the app is edge-to-edge on every Android version). */
    @Suppress("DEPRECATION")
    fun edgeToEdge(activity: Activity) {
        val w = activity.window
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false)
        } else {
            w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    /**
     * Reports the system bar sizes (plus the keyboard on Android 11+) to [onInsets] whenever they change.
     * Values are left, top, right, bottom in pixels.
     */
    @Suppress("DEPRECATION")
    fun insets(root: View, onInsets: (Int, Int, Int, Int) -> Unit) {
        root.setOnApplyWindowInsetsListener { _, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                onInsets(i.left, i.top, i.right, i.bottom)
            } else {
                onInsets(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            }
            ins
        }
        root.requestApplyInsets()
    }

    /** Pads [root] by the system bars so plain content never hides under them. */
    fun padForBars(root: View) {
        // The listener runs again after rotation and other config changes;
        // remember the original padding once so the bars are never added twice.
        val base = (root.getTag() as? IntArray)
            ?: intArrayOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
                .also { root.setTag(it) }
        insets(root) { il, itop, ir, ib ->
            root.setPadding(base[0] + il, base[1] + itop, base[2] + ir, base[3] + ib)
        }
    }
}
