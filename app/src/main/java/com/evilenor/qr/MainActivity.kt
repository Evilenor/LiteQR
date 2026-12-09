// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.TextView
import com.evilenor.qr.update.Updater
import java.io.File
import java.io.IOException

/** The scanner: live camera, a hint, three actions, and a bottom sheet for each result. */
class MainActivity : Activity() {

    private enum class State { NONE, NEED_PERMISSION, BLOCKED, ERROR }

    private lateinit var root: View
    private lateinit var preview: TextureView
    private lateinit var overlay: ScanOverlayView
    private lateinit var statusText: TextView
    private lateinit var statePanel: View
    private lateinit var stateText: TextView
    private lateinit var stateBtn: Button
    private lateinit var flashBtn: ImageButton
    private lateinit var topBar: View
    private lateinit var bottomPanel: View
    private lateinit var updateBar: View
    private lateinit var tvUpdate: TextView
    private lateinit var btnUpdate: Button

    private lateinit var camera: CameraController
    private val ui = Handler(Looper.getMainLooper())

    private var state = State.NONE
    private var flashOn = false
    private var scanLocked = false
    private var lastText: String? = null
    private var lastAt = 0L
    private var requestedThisRun = false

    // ---- self-update (GitHub releases) ----
    private var updInfo: Updater.Info? = null
    private var updFile: File? = null
    private var updChecking = false
    private var updBusy = false
    private var updCancel = false
    private var updRetried = false
    private var pendingInstall = false

    /** The silent update check, deferred until the first screen is up (see onResume). */
    private val deferredUpdateCheck = Runnable {
        if (!isFinishing) checkUpdate(false)
    }

    private val unlockScan = Runnable {
        scanLocked = false
        camera.paused = false
        overlay.reset()
    }

    companion object {
        private const val REQ_CAMERA = 101
        private const val REQ_IMAGE = 102
        private const val DONATE_URL = "https://the-evilenor.vercel.app/support"
        private const val MENU_UPDATE = 1
        private const val MENU_HISTORY_SAVE = 2
        private const val MENU_SETTINGS = 3
        private const val MENU_DONATE = 4
        private const val MENU_ABOUT = 5
        private const val MENU_AUTOZOOM = 6
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(this)
        setContentView(R.layout.activity_main)
        root = findViewById(R.id.root)
        preview = findViewById(R.id.preview)
        overlay = findViewById(R.id.overlay)
        statusText = findViewById(R.id.status_text)
        statePanel = findViewById(R.id.state_panel)
        stateText = findViewById(R.id.state_text)
        stateBtn = findViewById(R.id.state_btn)
        flashBtn = findViewById(R.id.flash_btn)
        topBar = findViewById(R.id.top_bar)
        bottomPanel = findViewById(R.id.bottom_panel)
        updateBar = findViewById(R.id.update_bar)
        tvUpdate = findViewById(R.id.tv_update)
        btnUpdate = findViewById(R.id.btn_update)

        camera = CameraController(this, preview, object : CameraController.Listener {
            override fun onCameraReady(hasFlash: Boolean) {
                if (isFinishing) return
                showState(State.NONE)
                flashBtn.visibility = if (hasFlash) View.VISIBLE else View.GONE
                flashOn = false
                updateFlashIcon()
            }

            override fun onCameraError(messageRes: Int) {
                if (isFinishing) return
                showState(State.ERROR, messageRes)
            }

            override fun onCode(text: String) {
                if (isFinishing) return
                overlay.found()
                handleCode(text)
            }

            override fun onTrack(box: RectF?) {
                if (isFinishing) return
                overlay.track(box)
            }
        })

        // Keep controls clear of the status bar, the navigation bar and display cut-outs.
        val pad = Ui.dp(this, 12f)
        Ui.insets(root) { l, t, r, b ->
            topBar.setPadding(pad + l, pad + t, pad + r, pad)
            bottomPanel.setPadding(pad + l, Ui.dp(this, 32f), pad + r, pad + b)
        }
        // The hint sits just under the scan frame, whatever the screen height.
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val lp = statusText.layoutParams as FrameLayout.LayoutParams
            val top = (overlay.frameBottom() + Ui.dp(this, 20f)).toInt()
            if (lp.topMargin != top) {
                lp.topMargin = top
                statusText.layoutParams = lp
            }
        }

        flashBtn.setOnClickListener {
            flashOn = !flashOn
            // If the camera is gone, leave the icon alone instead of toggling it.
            if (camera.setTorch(flashOn)) updateFlashIcon() else flashOn = !flashOn
        }
        camera.autoZoom = prefs().getBoolean("auto_zoom", true)
        findViewById<View>(R.id.menu_btn).setOnClickListener { showMenu(it) }
        findViewById<View>(R.id.donate_btn).setOnClickListener { openDonate() }
        findViewById<View>(R.id.btn_gallery).setOnClickListener { pickImage() }
        findViewById<View>(R.id.btn_create).setOnClickListener { startActivity(Intent(this, CreateActivity::class.java)) }
        findViewById<View>(R.id.btn_history).setOnClickListener { startActivity(Intent(this, HistoryActivity::class.java)) }
        btnUpdate.setOnClickListener { onUpdateClick() }

        // Pinch to zoom, tap to focus.
        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                camera.zoomBy(detector.scaleFactor)
                return true
            }
        })
        val taps = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: android.view.MotionEvent): Boolean {
                camera.focusAt(e.x, e.y)
                overlay.pulse(e.x, e.y)
                return true
            }
        })
        preview.setOnTouchListener { v, event ->
            scale.onTouchEvent(event)
            if (!scale.isInProgress) taps.onTouchEvent(event)
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) v.performClick()
            true
        }

        // Show a known pending update straight away (and a finished download).
        try { Updater.cleanup(this) } catch (_: Throwable) { }
        Updater.loadPending(this)?.let { showUpdate(it) }

        if (savedInstanceState == null) handleShared(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShared(intent)
    }

    /** Text shared to LiteQR from another app opens the same result sheet as a scan. */
    private fun handleShared(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val text = i.getStringExtra(Intent.EXTRA_TEXT)?.trim()
        i.action = null // handle each share once, not again after a rotation
        if (text.isNullOrEmpty()) return
        ui.post { if (!isFinishing && !scanLocked) handleCode(text.take(4000)) }
    }

    override fun onResume() {
        super.onResume()
        camera.paused = scanLocked
        ensureCamera()
        if (pendingInstall) {
            val ready = updInfo?.let { Updater.readyFile(this, it) }
            if (ready != null && Updater.canInstall(this)) {
                pendingInstall = false
                updFile = ready
                install(ready)
            }
        }
        ui.removeCallbacks(deferredUpdateCheck)
        ui.postDelayed(deferredUpdateCheck, 1200)
    }

    override fun onPause() {
        ui.removeCallbacks(deferredUpdateCheck) // never check while backgrounded
        camera.stop()
        flashOn = false
        updateFlashIcon()
        super.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        camera.stop()
        super.onDestroy()
    }

    // ---- camera permission and states ----

    private fun hasCamera(): Boolean =
        Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun prefs() = getSharedPreferences("liteqr", MODE_PRIVATE)

    private fun ensureCamera() {
        if (hasCamera()) {
            showState(State.NONE)
            camera.start()
            return
        }
        val blocked = Build.VERSION.SDK_INT >= 23 && prefs().getBoolean("cam_denied", false) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        showState(if (blocked) State.BLOCKED else State.NEED_PERMISSION)
        if (!blocked && !requestedThisRun && Build.VERSION.SDK_INT >= 23) {
            requestedThisRun = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA) return
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        prefs().edit().putBoolean("cam_denied", !granted).apply()
        // onResume follows when the permission dialog closes and opens the camera; this keeps the screen state right meanwhile.
        if (!isFinishing) ensureCamera()
    }

    private fun showState(s: State, errorMsg: Int = R.string.camera_error) {
        state = s
        val problem = s != State.NONE
        statePanel.visibility = if (problem) View.VISIBLE else View.GONE
        overlay.visibility = if (problem) View.INVISIBLE else View.VISIBLE
        statusText.visibility = if (problem) View.GONE else View.VISIBLE
        if (problem) flashBtn.visibility = View.INVISIBLE
        when (s) {
            State.NEED_PERMISSION -> {
                stateText.setText(R.string.need_camera)
                stateBtn.setText(R.string.allow_camera)
                stateBtn.setOnClickListener {
                    if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
                }
            }
            State.BLOCKED -> {
                stateText.setText(R.string.need_camera_settings)
                stateBtn.setText(R.string.open_settings)
                stateBtn.setOnClickListener { openAppSettings() }
            }
            State.ERROR -> {
                stateText.setText(errorMsg)
                stateBtn.setText(R.string.retry)
                stateBtn.setOnClickListener {
                    showState(State.NONE)
                    camera.restart()
                }
            }
            State.NONE -> statusText.setText(R.string.point_at_code)
        }
    }

    private fun updateFlashIcon() {
        flashBtn.setImageResource(if (flashOn) R.drawable.ic_flash_on else R.drawable.ic_flash_off)
        flashBtn.contentDescription = getString(if (flashOn) R.string.cd_flash_off else R.string.cd_flash_on)
    }

    // ---- scan results ----

    private fun handleCode(rawText: String) {
        // Trim once here, so history saves exactly what the sheet shows.
        val text = rawText.trim()
        if (text.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (text == lastText && now - lastAt < 2000) {
            // The same code still in frame right after closing its sheet: ignore it.
            camera.paused = scanLocked
            overlay.reset()
            return
        }
        lastText = text
        lastAt = now
        scanLocked = true
        camera.paused = true
        ui.removeCallbacks(unlockScan)
        buzz()
        HistoryStore.add(this, text)
        ResultSheet.show(this, text) {
            lastAt = SystemClock.elapsedRealtime()
            ui.removeCallbacks(unlockScan)
            ui.postDelayed(unlockScan, 600)
        }
    }

    @Suppress("DEPRECATION")
    private fun buzz() {
        try {
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (!vib.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
            else vib.vibrate(50)
        } catch (_: Exception) {
        }
    }

    // ---- scan from a picture ----

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(Intent.createChooser(intent, getString(R.string.cd_gallery)), REQ_IMAGE)
        } catch (_: Exception) {
            Ui.toast(this, R.string.image_error)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMAGE && resultCode == RESULT_OK) {
            data?.data?.let { scanImage(it) }
        }
    }

    private fun scanImage(uri: Uri) {
        statusText.setText(R.string.reading_image)
        Thread {
            var text: String? = null
            var failed = false
            try {
                text = decodeImage(uri)
            } catch (_: Throwable) { // includes OutOfMemoryError on huge pictures
                failed = true
            }
            val found = text
            val bad = failed
            ui.post {
                if (isFinishing) return@post
                if (state == State.NONE) statusText.setText(R.string.point_at_code)
                when {
                    found != null -> handleCode(found)
                    bad -> Ui.toast(this, R.string.image_error)
                    else -> Ui.toast(this, R.string.no_code_in_image)
                }
            }
        }.start()
    }

    @Suppress("DEPRECATION") // BitmapRegionDecoder.newInstance(fd, boolean): no region-decoding replacement exists.
    /**
     * Reads the picture at reduced size (a 200 MP photo never gets fully decoded), first at
     * ~2048 px, then ~1024 px. A failure on one pass (e.g. OOM on the 2048 px bitmap) falls
     * through to the next instead of aborting. A small code in a huge photo can vanish when
     * downsampled, so a huge photo also gets one native-resolution centre crop.
     */
    private fun decodeImage(uri: Uri): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("not an image")
        val side = maxOf(bounds.outWidth, bounds.outHeight)
        var previous = -1
        for (target in intArrayOf(2048, 1024)) {
            var sample = 1
            while (side / sample > target) sample *= 2
            if (sample == previous) continue
            previous = sample
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = try {
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            } catch (_: Throwable) {
                null
            } ?: continue
            try {
                QrCodec.decodeBitmap(bmp)?.let { return it }
            } catch (_: Throwable) {
                // Try the next pass instead of reporting the picture unreadable.
            } finally {
                bmp.recycle()
            }
        }
        if (side > 2048) {
            // Native-resolution centre crop: a small code in the middle of a huge photo.
            try {
                val crop = minOf(2048, minOf(bounds.outWidth, bounds.outHeight))
                val left = (bounds.outWidth - crop) / 2
                val top = (bounds.outHeight - crop) / 2
                val region = android.graphics.Rect(left, top, left + crop, top + crop)
                contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val decoder = android.graphics.BitmapRegionDecoder.newInstance(pfd.fileDescriptor, false)
                    val bmp = decoder?.decodeRegion(region, BitmapFactory.Options())
                    decoder?.recycle()
                    if (bmp != null) {
                        try {
                            QrCodec.decodeBitmap(bmp)?.let { return it }
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            } catch (_: Throwable) {
                // The downsampled passes already had their chance.
            }
        }
        return null
    }

    // ---- menu ----

    private fun showMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, MENU_UPDATE, 0, R.string.check_update)
        popup.menu.add(0, MENU_HISTORY_SAVE, 1, R.string.save_history).apply {
            isCheckable = true
            isChecked = HistoryStore.isEnabled(this@MainActivity)
        }
        popup.menu.add(0, MENU_AUTOZOOM, 2, R.string.auto_zoom).apply {
            isCheckable = true
            isChecked = camera.autoZoom
        }
        popup.menu.add(0, MENU_SETTINGS, 3, R.string.open_settings)
        popup.menu.add(0, MENU_DONATE, 4, R.string.donate_button)
        popup.menu.add(0, MENU_ABOUT, 5, R.string.about)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_UPDATE -> checkUpdate(true)
                MENU_HISTORY_SAVE -> {
                    if (item.isChecked) {
                        // Turning history off also deletes the saved scans, so ask first.
                        AlertDialog.Builder(this)
                            .setTitle(R.string.history_off_title)
                            .setMessage(R.string.history_off_message)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.turn_off) { _, _ ->
                                HistoryStore.clear(this)
                                HistoryStore.setEnabled(this, false)
                            }
                            .show()
                    } else {
                        HistoryStore.setEnabled(this, true)
                    }
                }
                MENU_AUTOZOOM -> {
                    camera.autoZoom = !item.isChecked
                    prefs().edit().putBoolean("auto_zoom", camera.autoZoom).apply()
                }
                MENU_SETTINGS -> openAppSettings()
                MENU_DONATE -> openDonate()
                MENU_ABOUT -> AlertDialog.Builder(this)
                    .setTitle(R.string.app_name)
                    .setMessage(getString(R.string.about_message, Updater.installedVersion(this)))
                    .setPositiveButton(R.string.ok, null)
                    .show()
            }
            true
        }
        popup.show()
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            Ui.toast(this, R.string.cannot_open)
        }
    }

    private fun openDonate() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DONATE_URL)))
        } catch (_: Exception) {
            Ui.toast(this, DONATE_URL)
        }
    }

    // ---- self-update (GitHub releases) ----

    /** Looks for a newer GitHub release. Silent on launch, reports the outcome when the user asked. */
    private fun checkUpdate(manual: Boolean) {
        if (updBusy || updChecking) return
        val prefs = getSharedPreferences("liteqr", MODE_PRIVATE)
        // Silent checks (on launch and when coming back to the app) run at most every 10 minutes. The check is a few hundred
        // bytes, so a release published a moment ago is seen the next time the app is opened. A failed check does not count.
        if (!manual && System.currentTimeMillis() - prefs.getLong("upd_check", 0L) < 10 * 60_000L) return
        updChecking = true
        try {
            Thread {
                var info: Updater.Info? = null
                var failed = false
                try {
                    info = Updater.check(this)
                } catch (t: Throwable) {
                    failed = true
                }
                val found = info
                if (!failed) {
                    updRetried = false
                    prefs.edit().putLong("upd_check", System.currentTimeMillis()).apply()
                    if (found != null) Updater.savePending(this, found) else Updater.clearPending(this)
                }
                ui.post {
                    updChecking = false
                    if (isFinishing || updBusy) return@post
                    if (failed && !manual && !updRetried) {
                        // Offline or a hiccup: try once more shortly instead of waiting for the next launch.
                        updRetried = true
                        ui.postDelayed(deferredUpdateCheck, 30_000)
                    }
                    if (found != null) {
                        showUpdate(found)
                        if (updFile == null) startDownload(found, autoInstall = false)
                    } else if (!failed) {
                        // Nothing newer than what is installed: drop any stale bar.
                        updInfo = null
                        updFile = null
                        updateBar.visibility = View.GONE
                    }
                    if (found == null && manual) {
                        val msg = if (failed) getString(R.string.update_check_failed)
                        else getString(R.string.update_up_to_date, Updater.installedVersion(this))
                        Ui.toast(this, msg)
                    }
                }
            }.start()
        } catch (_: Exception) {
            updChecking = false
        }
    }

    /** Shows the update bar: "Update" when it still has to be downloaded, "Install" when it is already on the phone. */
    private fun showUpdate(info: Updater.Info) {
        if (updInfo?.version != info.version || updFile == null) {
            updFile = Updater.readyFile(this, info)
        }
        updInfo = info
        tvUpdate.setOnClickListener { showWhatsNew() }
        if (updFile != null) {
            tvUpdate.text = getString(R.string.update_ready, info.version)
            btnUpdate.text = getString(R.string.update_install)
        } else {
            tvUpdate.text = getString(R.string.update_available, info.version)
            btnUpdate.text = getString(R.string.update)
        }
        btnUpdate.isEnabled = true
        updateBar.visibility = View.VISIBLE
    }

    private fun showWhatsNew() {
        val info = updInfo ?: return
        if (info.notes.isEmpty()) return
        // Release notes are Markdown; show them as plain, lightly cleaned text.
        val text = info.notes.replace(Regex("(?m)^#+\\s*"), "").replace("**", "").replace("`", "")
            .replace(Regex("\\[([^\\]]+)\\]\\(([^)]+)\\)"), "$1")
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.whats_new, info.version))
            .setMessage(text)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun onUpdateClick() {
        val ready = updFile
        if (ready != null && ready.isFile) {
            install(ready)
            return
        }
        if (ready != null) {
            // The saved APK is gone (storage cleaned): go back to "Update" and download again.
            updFile = null
            updInfo?.let { showUpdate(it) }
        }
        val info = updInfo ?: return
        if (updBusy) {
            updCancel = true
            btnUpdate.isEnabled = false
            return
        }
        startDownload(info, autoInstall = true)
    }

    /**
     * Downloads the update. The APK is tiny, so it is fetched as soon as it is found ([autoInstall] false): the bar then
     * says "Install" and one tap finishes the job. When the user taps Update, the installer opens right after the download.
     */
    private fun startDownload(info: Updater.Info, autoInstall: Boolean) {
        if (updBusy) return
        updBusy = true
        updCancel = false
        btnUpdate.text = getString(R.string.update_cancel)
        tvUpdate.text = getString(R.string.update_downloading, 0)
        try {
            Thread {
                var file: File? = null
                // Two attempts: a flaky connection should not need a second tap.
                for (attempt in 0 until 2) {
                    try {
                        file = Updater.download(
                            this, info,
                            { done, total ->
                                val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                                ui.post { tvUpdate.text = getString(R.string.update_downloading, pct) }
                            },
                            { isFinishing || updCancel }
                        )
                        break
                    } catch (t: Throwable) {
                        Log.w("LiteQR", "update download failed (attempt ${attempt + 1})", t)
                        if (isFinishing || updCancel) break
                        try { Thread.sleep(1500) } catch (_: InterruptedException) { break }
                    }
                }
                val done = file
                ui.post {
                    updBusy = false
                    if (isFinishing) return@post
                    if (done == null) {
                        if (updCancel || !autoInstall) {
                            tvUpdate.text = getString(R.string.update_available, info.version)
                        } else {
                            tvUpdate.text = getString(R.string.update_failed)
                        }
                        btnUpdate.text = getString(R.string.update)
                        btnUpdate.isEnabled = true
                    } else {
                        updFile = done
                        tvUpdate.text = getString(R.string.update_ready, info.version)
                        btnUpdate.text = getString(R.string.update_install)
                        btnUpdate.isEnabled = true
                        if (autoInstall) install(done)
                    }
                    updCancel = false
                }
            }.start()
        } catch (_: Exception) {
            updBusy = false
            btnUpdate.text = getString(R.string.update)
        }
    }

    private fun install(f: File) {
        if (!Updater.canInstall(this)) {
            pendingInstall = true
            Ui.toast(this, R.string.update_allow)
            try {
                startActivity(Updater.unknownSourcesIntent(this))
            } catch (_: Exception) {
            }
            return
        }
        try {
            startActivity(Updater.installIntent(f))
        } catch (_: Exception) {
            Ui.toast(this, R.string.update_install_failed)
        }
    }
}
