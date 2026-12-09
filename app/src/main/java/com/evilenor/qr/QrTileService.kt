// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

/**
 * Quick Settings tile: pull the shade down, tap LiteQR, the scanner opens at once.
 * Only the system can bind this service (BIND_QUICK_SETTINGS_TILE). API 24+.
 * The system never instantiates this service below API 24.
 */
@TargetApi(Build.VERSION_CODES.N)
class QrTileService : TileService() {
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("from_tile", true)
        }
        val launch = {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
            } catch (_: Exception) {
                startActivity(intent)
            }
        }
        if (isLocked) {
            // Locked: let the system show the lock screen and only then launch.
            // The tile never bypasses the lock screen.
            unlockAndRun(launch)
        } else {
            launch()
        }
    }
}
