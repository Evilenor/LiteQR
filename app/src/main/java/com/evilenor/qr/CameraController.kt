// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.view.TextureView

/**
 * Camera2 preview + QR analysis, built so that no lifecycle order can leak or crash the camera:
 *  - every camera call runs on one private thread; the UI thread only posts to it
 *  - each start() gets a new "generation"; callbacks from an older generation close what they got
 *  - stop() waits (briefly) until the camera is really released
 * The listener is always called on the main thread.
 */
class CameraController(
    private val context: Context,
    private val view: TextureView,
    private val listener: Listener
) {
    interface Listener {
        fun onCameraReady(hasFlash: Boolean)
        fun onCameraError()
        fun onCode(text: String)
    }

    private val main = Handler(Looper.getMainLooper())

    // Main-thread state
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    @Volatile private var generation = 0
    @Volatile private var previewSize: Size? = null
    @Volatile private var sensorOrientation = 90

    /** While true, frames are skipped (a result is on screen). */
    @Volatile var paused = false

    // Camera-thread state
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var request: CaptureRequest.Builder? = null
    private var activeRect: Rect? = null
    private var maxZoom = 1f
    private var zoom = 1f
    private var hasFlash = false
    private var flashOn = false
    private var opening = false
    private var retries = 0
    private var lastDecodeAt = 0L
    private val decoder = QrCodec.FrameDecoder()

    init {
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { if (thread != null) open() }
            override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) { applyTransform() }
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
        }
    }

    // ---- lifecycle (main thread) ----

    fun start() {
        if (thread != null) return
        val t = HandlerThread("liteqr-cam").also { it.start() }
        thread = t
        handler = Handler(t.looper)
        generation++
        retries = 0
        if (view.isAvailable) open()
    }

    /** Releases the camera completely. Safe to call at any time, also while the camera is still opening. */
    fun stop() {
        val t = thread ?: return
        val h = handler
        generation++
        thread = null
        handler = null
        h?.post { closeOnCameraThread() }
        // closeOnCameraThread quits the looper itself once the camera is really closed.
        try { t.join(900) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    fun restart() {
        stop()
        start()
    }

    fun setTorch(on: Boolean) {
        handler?.post { flashOn = on && hasFlash; applyRequest() }
    }

    fun zoomBy(factor: Float) {
        handler?.post {
            zoom = (zoom * factor).coerceIn(1f, maxZoom)
            applyRequest()
        }
    }

    private fun open() {
        val g = generation
        handler?.post { openOnCameraThread(g) }
    }

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < 23 || context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun fail(g: Int) {
        main.post { if (g == generation) listener.onCameraError() }
    }

    // ---- camera thread ----

    private fun openOnCameraThread(g: Int) {
        if (g != generation || device != null || opening || !hasPermission()) return
        try {
            val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = pickCamera(mgr) ?: return fail(g)
            val ch = mgr.getCameraCharacteristics(id)
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fail(g)
            sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            activeRect = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            maxZoom = (ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).coerceIn(1f, 8f)
            hasFlash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            zoom = 1f
            val size = chooseSize(map) ?: return fail(g)
            previewSize = size

            val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            r.setOnImageAvailableListener({ rd -> onImage(rd, g) }, handler)
            reader = r

            opening = true
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opening = false
                    if (g != generation) {
                        // Paused/stopped while the camera was opening: give it straight back.
                        camera.close()
                        closeOnCameraThread()
                        return
                    }
                    device = camera
                    startSession(g)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    opening = false
                    camera.close()
                    if (device === camera) device = null
                    if (g == generation) fail(g) else closeOnCameraThread()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    opening = false
                    camera.close()
                    if (device === camera) device = null
                    if (g != generation) { closeOnCameraThread(); return }
                    // Camera still being released by a previous screen: try again shortly.
                    if (error == CameraDevice.StateCallback.ERROR_CAMERA_IN_USE && retries++ < 3) {
                        releaseStreams()
                        handler?.postDelayed({ openOnCameraThread(g) }, 400)
                    } else {
                        fail(g)
                    }
                }
            }, handler)
        } catch (_: SecurityException) {
            opening = false; fail(g)
        } catch (_: CameraAccessException) {
            opening = false; fail(g)
        } catch (_: IllegalArgumentException) {
            opening = false; fail(g)
        } catch (_: RuntimeException) {
            opening = false; fail(g)
        }
    }

    private fun pickCamera(mgr: CameraManager): String? {
        var fallback: String? = null
        for (id in mgr.cameraIdList) {
            val facing = mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK) return id
            if (fallback == null) fallback = id
        }
        return fallback
    }

    /** A size both the preview and the analysis stream support, close to 720p and to the screen's shape. */
    private fun chooseSize(map: StreamConfigurationMap): Size? {
        val previewSizes = map.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
        val yuvSizes = (map.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()).toSet()
        var candidates = previewSizes.filter { it in yuvSizes && maxOf(it.width, it.height) <= 1920 && minOf(it.width, it.height) >= 480 }
        if (candidates.isEmpty()) candidates = previewSizes.filter { it in yuvSizes }
        if (candidates.isEmpty()) return null
        val vw = view.width
        val vh = view.height
        val screenRatio = if (vw > 0 && vh > 0) maxOf(vw, vh).toFloat() / minOf(vw, vh) else 16f / 9f
        val close = candidates.filter { Math.abs(it.width.toFloat() / it.height - screenRatio) < 0.12f }
        val pool = if (close.isNotEmpty()) close else candidates
        val target = 1280 * 720
        return pool.minByOrNull { Math.abs(it.width * it.height - target) }
    }

    private fun startSession(g: Int) {
        val cam = device ?: return
        val rd = reader ?: return fail(g)
        val size = previewSize ?: return fail(g)
        val tex = view.surfaceTexture ?: return fail(g)
        try {
            tex.setDefaultBufferSize(size.width, size.height)
            val surf = Surface(tex)
            previewSurface = surf
            val b = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(surf)
            b.addTarget(rd.surface)
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            request = b
            @Suppress("DEPRECATION")
            cam.createCaptureSession(listOf(surf, rd.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (g != generation || device !== cam) { s.close(); return }
                    session = s
                    applyRequest()
                    main.post {
                        if (g == generation) {
                            applyTransform()
                            listener.onCameraReady(hasFlash)
                        }
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    s.close()
                    fail(g)
                }
            }, handler)
        } catch (_: CameraAccessException) {
            fail(g)
        } catch (_: IllegalStateException) {
            fail(g)
        } catch (_: IllegalArgumentException) {
            fail(g)
        }
    }

    private fun applyRequest() {
        val s = session ?: return
        val b = request ?: return
        try {
            b.set(CaptureRequest.FLASH_MODE, if (flashOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            val a = activeRect
            if (a != null) {
                val w = (a.width() / zoom).toInt()
                val h = (a.height() / zoom).toInt()
                b.set(CaptureRequest.SCALER_CROP_REGION, Rect(a.centerX() - w / 2, a.centerY() - h / 2, a.centerX() + w / 2, a.centerY() + h / 2))
            }
            s.setRepeatingRequest(b.build(), null, null)
        } catch (_: Exception) {
            // Session closed meanwhile: nothing to update.
        }
    }

    private fun onImage(rd: ImageReader, g: Int) {
        val image = try { rd.acquireLatestImage() } catch (_: Exception) { null } ?: return
        try {
            if (g != generation || paused) return
            val now = SystemClock.elapsedRealtime()
            // Back off on slow phones: wait at least twice as long as the last decode took (120 to 450 ms).
            val gap = (decoder.lastMs * 2).coerceIn(120L, 450L)
            if (now - lastDecodeAt < gap) return
            lastDecodeAt = now
            val text = decoder.decode(image) ?: return
            if (g == generation && !paused) {
                paused = true
                main.post { if (g == generation) listener.onCode(text) }
            }
        } catch (_: Exception) {
            // A bad frame must never take the app down.
        } finally {
            image.close()
        }
    }

    private fun releaseStreams() {
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { reader?.close() } catch (_: Exception) {}
        reader = null
        try { previewSurface?.release() } catch (_: Exception) {}
        previewSurface = null
        request = null
    }

    private fun closeOnCameraThread() {
        try { session?.stopRepeating() } catch (_: Exception) {}
        releaseStreams()
        try { device?.close() } catch (_: Exception) {}
        device = null
        flashOn = false
        if (opening) {
            // openCamera is still in flight; its callback sees the old generation, closes the device and quits.
        } else {
            Looper.myLooper()?.quitSafely()
        }
    }

    // ---- preview shape (main thread) ----

    /** TextureView stretches the camera buffer to the view; scale it back so the picture fills the screen undistorted. */
    fun applyTransform() {
        val size = previewSize ?: return
        val vw = view.width.toFloat()
        val vh = view.height.toFloat()
        if (vw <= 0f || vh <= 0f) return
        val rotated = sensorOrientation % 180 != 0 // portrait phone, landscape sensor
        val cw = (if (rotated) size.height else size.width).toFloat()
        val ch = (if (rotated) size.width else size.height).toFloat()
        val s = maxOf(vw / cw, vh / ch)
        val m = Matrix()
        m.setScale(s * cw / vw, s * ch / vh, vw / 2f, vh / 2f)
        view.setTransform(m)
    }
}
