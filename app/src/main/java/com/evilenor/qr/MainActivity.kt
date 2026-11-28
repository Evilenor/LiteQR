// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.evilenor.qr.update.Updater
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var preview: TextureView
    private lateinit var statusText: TextView
    private lateinit var flashBtn: Button
    private lateinit var galleryBtn: Button
    private lateinit var quickToggle: Button
    private lateinit var quickPanel: LinearLayout
    private lateinit var createBtn: Button
    private lateinit var historyBtn: Button
    private lateinit var updateBar: View
    private lateinit var tvUpdate: TextView
    private lateinit var btnUpdate: Button

    private var cameraDevice: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var previewRequest: CaptureRequest.Builder? = null
    private var flashOn = false
    private var scanningPaused = false
    private var lastDecodeAt = 0L
    private var lastResult: String? = null
    private var lastResultAt = 0L
    private var cameraId: String? = null
    private var zoomRatio = 1f
    private var maxZoom = 1f
    private var scaleDetector: ScaleGestureDetector? = null

    // ---- self-update (same as LiteDocs) ----
    private val ui = Handler(Looper.getMainLooper())
    private var updInfo: Updater.Info? = null
    private var updFile: File? = null
    private var updChecking = false
    private var updBusy = false
    private var updCancel = false
    private var pendingInstall = false

    /** The silent update check, deferred until the first screen is up (see onResume). */
    private val deferredUpdateCheck = Runnable {
        if (!isFinishing) checkUpdate(false)
    }

    companion object {
        private const val REQ_CAMERA = 101
        private const val REQ_IMAGE = 102
        private const val DONATE_URL = "https://the-evilenor.vercel.app/support"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        preview = findViewById(R.id.preview)
        statusText = findViewById(R.id.status_text)
        flashBtn = findViewById(R.id.flash_btn)
        galleryBtn = findViewById(R.id.gallery_btn)
        quickToggle = findViewById(R.id.quick_toggle)
        quickPanel = findViewById(R.id.quick_panel)
        createBtn = findViewById(R.id.create_btn)
        historyBtn = findViewById(R.id.history_btn)
        updateBar = findViewById(R.id.update_bar)
        tvUpdate = findViewById(R.id.tv_update)
        btnUpdate = findViewById(R.id.btn_update)
        findViewById<TextView>(R.id.copyright_text).text =
            getString(R.string.about_footer, Updater.installedVersion(this))

        flashBtn.setOnClickListener { toggleFlash() }
        galleryBtn.setOnClickListener { pickImage() }
        createBtn.setOnClickListener { showCreateDialog(null) }
        historyBtn.setOnClickListener { showHistoryDialog() }
        findViewById<Button>(R.id.copy_last_btn).setOnClickListener { copyLast() }
        findViewById<Button>(R.id.clear_history_btn).setOnClickListener { clearHistory() }
        findViewById<Button>(R.id.open_settings_btn).setOnClickListener { openAppSettings() }
        findViewById<Button>(R.id.check_update_btn).setOnClickListener { checkUpdate(true) }
        findViewById<Button>(R.id.donate_btn).setOnClickListener { openDonate() }
        btnUpdate.setOnClickListener { onUpdateClick() }

        // Quick menu: ▲ collapses, ▼ expands. This is the fast-access bar the user asked for.
        quickToggle.setOnClickListener {
            val expanded = quickPanel.visibility == View.VISIBLE
            quickPanel.visibility = if (expanded) View.GONE else View.VISIBLE
            quickToggle.text = if (expanded) getString(R.string.quick_expand) else getString(R.string.quick_collapse)
        }

        // Pinch to zoom while scanning.
        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomRatio = (zoomRatio * detector.scaleFactor).coerceIn(1f, maxZoom)
                applyZoom()
                return true
            }
        })
        preview.setOnTouchListener { _, event ->
            scaleDetector?.onTouchEvent(event)
            true
        }

        preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { maybeOpenCamera() }
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }

        // Show a known pending update straight away (and a finished download).
        try { Updater.cleanup(this) } catch (_: Throwable) { }
        Updater.loadPending(this)?.let { showUpdate(it) }

        if (intent?.action == Intent.ACTION_SEND && intent?.type == "text/plain") {
            showCreateDialog(intent.getStringExtra(Intent.EXTRA_TEXT))
        }
    }

    override fun onResume() {
        super.onResume()
        startBackground()
        maybeOpenCamera()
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
        closeCamera()
        stopBackground()
        ui.removeCallbacks(deferredUpdateCheck) // never check while backgrounded
        super.onPause()
    }

    // ---- permissions ----

    private fun hasCamera(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true // Permissions are granted at install below API 23.
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    private fun maybeOpenCamera() {
        if (!hasCamera()) {
            if (Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            statusText.setText(R.string.need_camera)
            return
        }
        if (preview.isAvailable) openCamera()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                maybeOpenCamera()
            } else {
                statusText.setText(R.string.need_camera)
                Toast.makeText(this, R.string.need_camera, Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMAGE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.openInputStream(uri)?.use { stream ->
                    var bmp = BitmapFactory.decodeStream(stream) ?: run {
                        Toast.makeText(this, R.string.image_error, Toast.LENGTH_SHORT).show()
                        return
                    }
                    // Downscale huge images: ZXing only needs ~1600px on the long side.
                    val maxSide = maxOf(bmp.width, bmp.height)
                    if (maxSide > 1600) {
                        val scale = 1600f / maxSide
                        bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
                    }
                    val text = QrCodec.decodeBitmap(bmp)
                    if (text != null) onCodeFound(text)
                    else Toast.makeText(this, R.string.no_code_in_image, Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                Toast.makeText(this, R.string.image_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun openDonate() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DONATE_URL)))
        } catch (_: Exception) {
            Toast.makeText(this, DONATE_URL, Toast.LENGTH_LONG).show()
        }
    }

    // ---- camera ----

    private fun startBackground() {
        backgroundThread = HandlerThread("qr-cam").also { it.start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackground() {
        try { backgroundThread?.quitSafely(); backgroundThread?.join(500) } catch (_: Exception) {}
        backgroundThread = null
        backgroundHandler = null
    }

    private fun openCamera() {
        if (cameraDevice != null) return
        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            var chosen: String? = null
            for (id in manager.cameraIdList) {
                val c = manager.getCameraCharacteristics(id)
                val facing = c.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) { chosen = id; break }
                if (chosen == null) chosen = id
            }
            cameraId = chosen ?: return
            try {
                val chars = manager.getCameraCharacteristics(cameraId!!)
                maxZoom = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
            } catch (_: Exception) {
                maxZoom = 1f
            }
            val size = Size(1280, 720)
            imageReader = ImageReader.newInstance(size.width, size.height, android.graphics.ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ reader ->
                    val image = try { reader.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
                    try {
                        val now = System.currentTimeMillis()
                        if (!scanningPaused && now - lastDecodeAt > 150) {
                            lastDecodeAt = now
                            val text = QrCodec.decodeYuv(image)
                            if (text != null) runOnUiThread { onCodeFound(text) }
                        }
                    } finally {
                        image.close()
                    }
                }, backgroundHandler)
            }
            if (Build.VERSION.SDK_INT >= 23) {
                if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
            }
            manager.openCamera(cameraId!!, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createSession()
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); cameraDevice = null }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); cameraDevice = null }
            }, backgroundHandler)
        } catch (e: Exception) {
            statusText.setText(R.string.camera_error)
        }
    }

    private fun createSession() {
        val camera = cameraDevice ?: return
        val reader = imageReader ?: return
        val texture = preview.surfaceTexture ?: return
        texture.setDefaultBufferSize(1280, 720)
        val previewSurface = Surface(texture)
        try {
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }
            previewRequest = builder
            camera.createCaptureSession(listOf(previewSurface, reader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try { s.setRepeatingRequest(builder.build(), null, backgroundHandler) } catch (_: Exception) {}
                    statusText.setText(R.string.point_at_code)
                }
                override fun onConfigureFailed(s: CameraCaptureSession) { statusText.setText(R.string.camera_error) }
            }, backgroundHandler)
        } catch (_: Exception) {
            statusText.setText(R.string.camera_error)
        }
    }

    private fun closeCamera() {
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        flashOn = false
        zoomRatio = 1f
        updateFlashButton()
    }

    private fun toggleFlash() {
        flashOn = !flashOn
        val builder = previewRequest ?: return
        val s = session ?: return
        try {
            builder.set(CaptureRequest.FLASH_MODE, if (flashOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            s.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (_: Exception) {}
        updateFlashButton()
    }

    private fun updateFlashButton() {
        flashBtn.text = if (flashOn) getString(R.string.flash_on) else getString(R.string.flash_off)
    }

    private fun applyZoom() {
        val builder = previewRequest ?: return
        val s = session ?: return
        try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val chars = manager.getCameraCharacteristics(cameraId ?: return)
            val rect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
            val ratio = zoomRatio.coerceIn(1f, maxZoom)
            val cx = rect.centerX()
            val cy = rect.centerY()
            val w = (rect.width() / ratio).toInt()
            val h = (rect.height() / ratio).toInt()
            builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2))
            s.setRepeatingRequest(builder.build(), null, backgroundHandler)
        } catch (_: Exception) {}
    }

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }
        try {
            startActivityForResult(Intent.createChooser(intent, getString(R.string.gallery)), REQ_IMAGE)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.image_error, Toast.LENGTH_SHORT).show()
        }
    }

    // ---- result ----

    private fun onCodeFound(text: String) {
        val now = System.currentTimeMillis()
        if (text == lastResult && now - lastResultAt < 2000) return
        lastResult = text
        lastResultAt = now
        scanningPaused = true
        try {
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
            else @Suppress("DEPRECATION") vib.vibrate(60)
        } catch (_: Exception) {}
        HistoryStore.add(this, text)
        showResultDialog(text)
    }

    private fun showResultDialog(text: String) {
        val kind = HistoryStore.kindOf(text)
        val builder = AlertDialog.Builder(this)
            .setTitle(when (kind) {
                "url" -> getString(R.string.result_url)
                "wifi" -> getString(R.string.result_wifi)
                "tel" -> getString(R.string.result_tel)
                "mail" -> getString(R.string.result_mail)
                "contact" -> getString(R.string.result_contact)
                else -> getString(R.string.result_text)
            })
            .setMessage(text)
            .setPositiveButton(R.string.copy) { _, _ -> copyText(text) }
            .setNeutralButton(R.string.close) { _, _ -> scanningPaused = false }
            .setOnCancelListener { scanningPaused = false }
        when (kind) {
            "url", "tel", "mail", "geo" -> {
                builder.setNegativeButton(R.string.open) { _, _ ->
                    scanningPaused = false
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(text))) } catch (_: Exception) {
                        Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "wifi" -> {
                if (Build.VERSION.SDK_INT >= 29) {
                    builder.setNegativeButton(R.string.wifi_connect) { _, _ ->
                        scanningPaused = false
                        connectWifi(text)
                    }
                }
            }
            "contact" -> {
                builder.setNegativeButton(R.string.add_contact) { _, _ ->
                    scanningPaused = false
                    addContact(text)
                }
            }
        }
        builder.show()
    }

    private fun connectWifi(text: String) {
        if (Build.VERSION.SDK_INT < 29) return
        val wifi = QrPayloads.parseWifi(text) ?: return
        // WEP networks cannot be suggested through this API.
        if (wifi.security.equals("WEP", true) && wifi.password.isNotEmpty()) {
            Toast.makeText(this, R.string.wifi_failed, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val suggestion = WifiNetworkSuggestion.Builder()
                .setSsid(wifi.ssid)
                .apply {
                    if (wifi.password.isNotEmpty()) {
                        if (wifi.security.equals("WPA3", true)) setWpa3Passphrase(wifi.password)
                        else setWpa2Passphrase(wifi.password)
                    }
                    if (wifi.hidden) setIsHiddenSsid(true)
                }
                .build()
            val manager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val status = manager.addNetworkSuggestions(listOf(suggestion))
            Toast.makeText(
                this,
                if (status == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) R.string.wifi_suggested else R.string.wifi_failed,
                Toast.LENGTH_LONG
            ).show()
        } catch (_: Exception) {
            Toast.makeText(this, R.string.wifi_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun addContact(text: String) {
        val c = QrPayloads.parseVCard(text)
        try {
            val intent = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).apply {
                if (c.name.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NAME, c.name)
                if (c.phone.isNotBlank()) putExtra(ContactsContract.Intents.Insert.PHONE, c.phone)
                if (c.email.isNotBlank()) putExtra(ContactsContract.Intents.Insert.EMAIL, c.email)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.cannot_add_contact, Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyText(text: String) {
        scanningPaused = false
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("LiteQR", text))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun copyLast() {
        val last = HistoryStore.load(this).firstOrNull()
        if (last == null) Toast.makeText(this, R.string.history_empty, Toast.LENGTH_SHORT).show()
        else copyText(last.text)
    }

    private fun clearHistory() {
        HistoryStore.clear(this)
        Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show()
    }

    // ---- create QR ----

    // Type indices match R.array.create_types: 0 text, 1 link, 2 wi-fi, 3 phone, 4 email, 5 contact, 6 location.
    private fun showCreateDialog(prefill: String?) {
        val view = layoutInflater.inflate(R.layout.dialog_create, null)
        val typeSpinner = view.findViewById<Spinner>(R.id.create_type)
        val input = view.findViewById<EditText>(R.id.create_input)
        val ssidInput = view.findViewById<EditText>(R.id.create_wifi_ssid)
        val passInput = view.findViewById<EditText>(R.id.create_wifi_password)
        val nameInput = view.findViewById<EditText>(R.id.create_contact_name)
        val phoneInput = view.findViewById<EditText>(R.id.create_contact_phone)
        val emailInput = view.findViewById<EditText>(R.id.create_contact_email)
        val latInput = view.findViewById<EditText>(R.id.create_geo_lat)
        val lngInput = view.findViewById<EditText>(R.id.create_geo_lng)
        val image = view.findViewById<ImageView>(R.id.create_image)
        val generateBtn = view.findViewById<Button>(R.id.generate_btn)
        val saveBtn = view.findViewById<Button>(R.id.save_qr_btn)
        val shareBtn = view.findViewById<Button>(R.id.share_qr_btn)
        if (prefill != null) input.setText(prefill)
        var current: Bitmap? = null
        var currentPayload = ""
        val types = resources.getStringArray(R.array.create_types)
        typeSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, types).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        typeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, v: View?, pos: Int, id: Long) {
                input.visibility = if (pos == 2 || pos == 5 || pos == 6) View.GONE else View.VISIBLE
                ssidInput.visibility = if (pos == 2) View.VISIBLE else View.GONE
                passInput.visibility = if (pos == 2) View.VISIBLE else View.GONE
                nameInput.visibility = if (pos == 5) View.VISIBLE else View.GONE
                phoneInput.visibility = if (pos == 5) View.VISIBLE else View.GONE
                emailInput.visibility = if (pos == 5) View.VISIBLE else View.GONE
                latInput.visibility = if (pos == 6) View.VISIBLE else View.GONE
                lngInput.visibility = if (pos == 6) View.VISIBLE else View.GONE
                input.hint = when (pos) {
                    1 -> getString(R.string.create_hint_url)
                    3 -> getString(R.string.create_hint_tel)
                    4 -> getString(R.string.create_hint_mail)
                    else -> getString(R.string.create_hint)
                }
                image.visibility = View.GONE
                saveBtn.visibility = View.GONE
                shareBtn.visibility = View.GONE
                current = null
            }
            override fun onNothingSelected(parent: AdapterView<*>) {}
        }
        generateBtn.setOnClickListener {
            val pos = typeSpinner.selectedItemPosition
            val payload: String? = when (pos) {
                1 -> {
                    val u = input.text.toString().trim()
                    if (u.isBlank()) null
                    else if (u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)) u
                    else "https://$u"
                }
                2 -> {
                    val ssid = ssidInput.text.toString().trim()
                    if (ssid.isEmpty()) null else QrPayloads.buildWifi(ssid, passInput.text.toString())
                }
                3 -> {
                    val t = input.text.toString().trim()
                    if (t.isBlank()) null else "tel:$t"
                }
                4 -> {
                    val m = input.text.toString().trim()
                    if (m.isBlank()) null else "mailto:$m"
                }
                5 -> {
                    val n = nameInput.text.toString()
                    val p = phoneInput.text.toString()
                    val e = emailInput.text.toString()
                    if (n.isBlank() && p.isBlank() && e.isBlank()) null else QrPayloads.buildVCard(n, p, e)
                }
                6 -> {
                    val la = latInput.text.toString().trim()
                    val ln = lngInput.text.toString().trim()
                    if (la.isBlank() || ln.isBlank()) null else "geo:$la,$ln"
                }
                else -> input.text.toString().trim().ifBlank { null }
            }
            if (payload == null) {
                Toast.makeText(this, R.string.enter_text, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val bmp = QrCodec.encode(payload, 640)
            if (bmp == null) { Toast.makeText(this, R.string.generate_failed, Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            current = bmp
            currentPayload = payload
            image.setImageBitmap(bmp)
            image.visibility = View.VISIBLE
            saveBtn.visibility = View.VISIBLE
            shareBtn.visibility = View.VISIBLE
        }
        saveBtn.setOnClickListener {
            val bmp = current ?: return@setOnClickListener
            val uri = saveBitmap(bmp, currentPayload)
            if (uri != null) Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
            else Toast.makeText(this, R.string.save_failed, Toast.LENGTH_SHORT).show()
        }
        shareBtn.setOnClickListener {
            val bmp = current ?: return@setOnClickListener
            val uri = saveBitmap(bmp, currentPayload)
            if (uri != null) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, getString(R.string.share)))
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.create_title)
            .setView(view)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun saveBitmap(bmp: Bitmap, seed: String): Uri? {
        return try {
            val name = "LiteQR-" + System.currentTimeMillis() + ".png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/LiteQR")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            uri
        } catch (_: Exception) {
            null
        }
    }

    // ---- history ----

    private fun showHistoryDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_history, null)
        val list = view.findViewById<ListView>(R.id.history_list)
        val empty = view.findViewById<TextView>(R.id.history_empty)
        val items = HistoryStore.load(this)
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        val labels = items.map { fmt.format(Date(it.time)) + "  •  " + it.text.take(80) }
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.history_title)
            .setView(view)
            .setPositiveButton(R.string.close, null)
            .setNeutralButton(R.string.clear_all) { _, _ -> clearHistory() }
            .create()
        list.setOnItemClickListener { _, _, pos, _ ->
            dialog.dismiss()
            showResultDialog(items[pos].text)
        }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            HistoryStore.removeAt(this, pos)
            dialog.dismiss()
            showHistoryDialog()
            true
        }
        dialog.show()
    }

    // ---- self-update (same as LiteDocs) ----

    /** Looks for a newer GitHub release. Silent on launch, reports the outcome when the user asked. */
    private fun checkUpdate(manual: Boolean) {
        if (updBusy || updChecking) return
        val prefs = getSharedPreferences("liteqr", MODE_PRIVATE)
        // Silent checks (on launch and when coming back to the app) run at most every 6 hours.
        if (!manual && System.currentTimeMillis() - prefs.getLong("upd_check", 0L) < 6 * 3600_000L) return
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
                    prefs.edit().putLong("upd_check", System.currentTimeMillis()).apply()
                    if (found != null) Updater.savePending(this, found) else Updater.clearPending(this)
                }
                ui.post {
                    updChecking = false
                    if (isFinishing || updBusy) return@post
                    if (found != null) {
                        showUpdate(found)
                    } else if (!failed) {
                        // Nothing newer than what is installed: drop any stale bar.
                        updInfo = null
                        updFile = null
                        updateBar.visibility = View.GONE
                    }
                    if (found == null && manual) {
                        val msg = if (failed) getString(R.string.update_check_failed)
                        else getString(R.string.update_up_to_date, Updater.installedVersion(this))
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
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
        updBusy = true
        updCancel = false
        btnUpdate.text = getString(R.string.update_cancel)
        tvUpdate.text = getString(R.string.update_downloading, 0)
        try {
            Thread {
                var file: File? = null
                try {
                    file = Updater.download(
                        this, info,
                        { done, total ->
                            val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                            ui.post { tvUpdate.text = getString(R.string.update_downloading, pct) }
                        },
                        { isFinishing || updCancel }
                    )
                } catch (t: Throwable) {
                    Log.w("LiteQR", "update download failed", t)
                }
                val done = file
                ui.post {
                    updBusy = false
                    if (isFinishing) return@post
                    if (done == null) {
                        if (updCancel) {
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
                        install(done)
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
            Toast.makeText(this, R.string.update_allow, Toast.LENGTH_LONG).show()
            try {
                startActivity(Updater.unknownSourcesIntent(this))
            } catch (_: Exception) {
            }
            return
        }
        try {
            startActivity(Updater.installIntent(f))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.update_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
