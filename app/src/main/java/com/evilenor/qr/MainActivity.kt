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
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var preview: TextureView
    private lateinit var statusText: TextView
    private lateinit var flashBtn: Button
    private lateinit var quickToggle: Button
    private lateinit var quickPanel: LinearLayout
    private lateinit var createBtn: Button
    private lateinit var historyBtn: Button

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

    companion object {
        private const val REQ_CAMERA = 101
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        preview = findViewById(R.id.preview)
        statusText = findViewById(R.id.status_text)
        flashBtn = findViewById(R.id.flash_btn)
        quickToggle = findViewById(R.id.quick_toggle)
        quickPanel = findViewById(R.id.quick_panel)
        createBtn = findViewById(R.id.create_btn)
        historyBtn = findViewById(R.id.history_btn)

        flashBtn.setOnClickListener { toggleFlash() }
        createBtn.setOnClickListener { showCreateDialog(null) }
        historyBtn.setOnClickListener { showHistoryDialog() }
        findViewById<Button>(R.id.copy_last_btn).setOnClickListener { copyLast() }
        findViewById<Button>(R.id.clear_history_btn).setOnClickListener { clearHistory() }
        findViewById<Button>(R.id.open_settings_btn).setOnClickListener { openAppSettings() }

        // Quick menu: ▲ collapses, ▼ expands. This is the fast-access bar the user asked for.
        quickToggle.setOnClickListener {
            val expanded = quickPanel.visibility == View.VISIBLE
            quickPanel.visibility = if (expanded) View.GONE else View.VISIBLE
            quickToggle.text = if (expanded) getString(R.string.quick_expand) else getString(R.string.quick_collapse)
        }

        preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { maybeOpenCamera() }
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }

        if (intent?.action == Intent.ACTION_SEND && intent?.type == "text/plain") {
            showCreateDialog(intent.getStringExtra(Intent.EXTRA_TEXT))
        }
    }

    override fun onResume() {
        super.onResume()
        startBackground()
        maybeOpenCamera()
    }

    override fun onPause() {
        closeCamera()
        stopBackground()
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

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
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
                else -> getString(R.string.result_text)
            })
            .setMessage(text)
            .setPositiveButton(R.string.copy) { _, _ -> copyText(text) }
            .setNeutralButton(R.string.close) { _, _ -> scanningPaused = false }
            .setOnCancelListener { scanningPaused = false }
        if (kind == "url" || kind == "tel" || kind == "mail" || kind == "geo") {
            builder.setNegativeButton(R.string.open) { _, _ ->
                scanningPaused = false
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(text))) } catch (_: Exception) {
                    Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
                }
            }
        }
        builder.show()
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

    private fun showCreateDialog(prefill: String?) {
        val view = layoutInflater.inflate(R.layout.dialog_create, null)
        val input = view.findViewById<EditText>(R.id.create_input)
        val image = view.findViewById<ImageView>(R.id.create_image)
        val generateBtn = view.findViewById<Button>(R.id.generate_btn)
        val saveBtn = view.findViewById<Button>(R.id.save_qr_btn)
        val shareBtn = view.findViewById<Button>(R.id.share_qr_btn)
        if (prefill != null) input.setText(prefill)
        var current: Bitmap? = null
        generateBtn.setOnClickListener {
            val text = input.text.toString()
            if (text.isBlank()) { Toast.makeText(this, R.string.enter_text, Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            val bmp = QrCodec.encode(text, 640)
            if (bmp == null) { Toast.makeText(this, R.string.generate_failed, Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            current = bmp
            image.setImageBitmap(bmp)
            image.visibility = View.VISIBLE
            saveBtn.visibility = View.VISIBLE
            shareBtn.visibility = View.VISIBLE
        }
        saveBtn.setOnClickListener {
            val bmp = current ?: return@setOnClickListener
            val uri = saveBitmap(bmp, input.text.toString())
            if (uri != null) Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
            else Toast.makeText(this, R.string.save_failed, Toast.LENGTH_SHORT).show()
        }
        shareBtn.setOnClickListener {
            val bmp = current ?: return@setOnClickListener
            val uri = saveBitmap(bmp, input.text.toString())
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
}
