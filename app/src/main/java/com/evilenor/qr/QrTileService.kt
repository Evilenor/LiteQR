package com.evilenor.qr

import android.annotation.TargetApi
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
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("from_tile", true)
        }
        try {
            startActivityAndCollapse(intent)
        } catch (_: Exception) {
            startActivity(intent)
        }
    }
}
