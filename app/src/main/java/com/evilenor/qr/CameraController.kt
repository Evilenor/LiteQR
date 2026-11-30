// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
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
 *
 * Scanning is adaptive instead of tied to a fixed box on screen:
 *  - the whole visible picture is analysed, so a code can be anywhere on screen and at any size
 *  - a code that is found but too small to read (or too far, or blurry) is tracked, and the camera zooms
 *    in on it by itself; it zooms back out when the code leaves
 *  - tapping the picture focuses there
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

        /** Outline of the code in view coordinates while a QR code is in view, null when none is. */
        fun onTrack(box: RectF?)
    }

    private val main = Handler(Looper.getMainLooper())

    // Main-thread state
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    @Volatile private var generation = 0
    @Volatile private var previewSize: Size? = null
    @Volatile private var sensorOrientation = 90

    /** Let the camera zoom in on a small code by itself (the user can turn this off in the menu). */
    @Volatile var autoZoom = true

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
    private var maxAfRegions = 0
    private var hasFlash = false
    private var flashOn = false
    private var opening = false
    private var retries = 0
    private var lastDecodeAt = 0L
    private val decoder = QrCodec.FrameDecoder()

    // Zoom: current value and target, plus the centre of the zoomed area (0..1 across the sensor).
    private var zoom = 1f
    private var zoomTarget = 1f
    private var cx = 0.5f
    private var cy = 0.5f
    private var cxTarget = 0.5f
    private var cyTarget = 0.5f
    private var animating = false
    private var autoZoomed = false
    private var manualUntil = 0L
    private var lastSeenAt = 0L
    private var lastZoomDecision = 0L
    private var trackShown = false

    private val zoomStep = Runnable { animating = false; stepZoom() }
    private val clearFocus = Runnable { releaseFocusOnCameraThread() }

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

    /** Pinch zoom. Takes over from the automatic zoom for a few seconds. */
    fun zoomBy(factor: Float) {
        handler?.post {
            zoom = (zoom * factor).coerceIn(1f, maxZoom)
            zoomTarget = zoom
            if (zoom <= 1.01f) { cx = 0.5f; cy = 0.5f }
            cxTarget = cx
            cyTarget = cy
            autoZoomed = false
            manualUntil = SystemClock.elapsedRealtime() + 5000
            applyRequest()
        }
    }

    /** Tap to focus: [x], [y] are in view pixels. */
    fun focusAt(x: Float, y: Float) {
        handler?.post { focusOnCameraThread(x, y) }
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
            maxAfRegions = ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
            hasFlash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            resetZoomState()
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

    private fun resetZoomState() {
        zoom = 1f; zoomTarget = 1f
        cx = 0.5f; cy = 0.5f; cxTarget = 0.5f; cyTarget = 0.5f
        animating = false; autoZoomed = false
        manualUntil = 0L; lastSeenAt = 0L; lastZoomDecision = 0L; trackShown = false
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

    /** The sensor area currently shown: the whole sensor, or the zoomed part of it around (cx, cy). */
    private fun cropRect(): RectF? {
        val a = activeRect ?: return null
        val w = a.width() / zoom
        val h = a.height() / zoom
        val left = (a.left + cx * a.width() - w / 2f).coerceIn(a.left.toFloat(), a.right - w)
        val top = (a.top + cy * a.height() - h / 2f).coerceIn(a.top.toFloat(), a.bottom - h)
        return RectF(left, top, left + w, top + h)
    }

    private fun applyRequest() {
        val s = session ?: return
        val b = request ?: return
        try {
            b.set(CaptureRequest.FLASH_MODE, if (flashOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            val r = cropRect()
            if (r != null) {
                b.set(CaptureRequest.SCALER_CROP_REGION, Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()))
            }
            s.setRepeatingRequest(b.build(), null, null)
        } catch (_: Exception) {
            // Session closed meanwhile: nothing to update.
        }
    }

    // ---- zoom animation (camera thread) ----

    private fun kickZoom() {
        if (!animating) stepZoom()
    }

    private fun stepZoom() {
        val dz = zoomTarget - zoom
        val dx = cxTarget - cx
        val dy = cyTarget - cy
        if (Math.abs(dz) < 0.01f && Math.abs(dx) < 0.003f && Math.abs(dy) < 0.003f) {
            zoom = zoomTarget; cx = cxTarget; cy = cyTarget
            applyRequest()
            return
        }
        zoom += dz * 0.3f
        cx += dx * 0.3f
        cy += dy * 0.3f
        applyRequest()
        animating = true
        handler?.postDelayed(zoomStep, 33)
    }

    // ---- frame <-> screen geometry (see ScanGeometry) ----

    private fun geometry(w: Int, h: Int) =
        ScanGeometry(sensorOrientation, w, h, view.width.toFloat(), view.height.toFloat())

    private fun rectOf(a: FloatArray) = RectF(a[0], a[1], a[2], a[3])

    /** Frame pixels to a point on the sensor, as 0..1 across the sensor's active area. */
    private fun frameToSensor(fx: Float, fy: Float, w: Int, h: Int): FloatArray? {
        val a = activeRect ?: return null
        val r = cropRect() ?: return null
        val e = effective(r, w, h)
        val sx = e.left + fx / w * e.width()
        val sy = e.top + fy / h * e.height()
        return floatArrayOf((sx - a.left) / a.width(), (sy - a.top) / a.height())
    }

    /** The sensor delivers the largest area of the crop region that has the stream's shape, centred in it. */
    private fun effective(r: RectF, w: Int, h: Int): RectF {
        val ra = r.width() / r.height()
        val oa = w.toFloat() / h
        val ew: Float
        val eh: Float
        if (ra > oa) { eh = r.height(); ew = eh * oa } else { ew = r.width(); eh = ew / oa }
        return RectF(r.centerX() - ew / 2f, r.centerY() - eh / 2f, r.centerX() + ew / 2f, r.centerY() + eh / 2f)
    }

    // ---- analysis (camera thread) ----

    private fun onImage(rd: ImageReader, g: Int) {
        val image = try { rd.acquireLatestImage() } catch (_: Exception) { null } ?: return
        try {
            if (g != generation || paused) return
            val now = SystemClock.elapsedRealtime()
            zoomOutIfCodeGone(now)
            // Back off on slow phones: wait at least twice as long as the last decode took (120 to 450 ms).
            val gap = (decoder.lastMs * 2).coerceIn(120L, 450L)
            if (now - lastDecodeAt < gap) return
            lastDecodeAt = now

            val w = image.width
            val h = image.height
            val geo = geometry(w, h)
            val crop = geo.visibleCrop()
            val scan = decoder.decode(image, crop[0], crop[1], crop[2], crop[3])
            if (g != generation || paused) return

            val text = scan?.text
            val box = scan?.box
            if (text != null) {
                paused = true
                val where = if (box != null) rectOf(geo.boxToView(box)) else null
                main.post {
                    if (g == generation) {
                        listener.onTrack(where)
                        listener.onCode(text)
                    }
                }
            } else if (box != null) {
                lastSeenAt = now
                trackShown = true
                val where = rectOf(geo.boxToView(box))
                main.post { if (g == generation && !paused) listener.onTrack(where) }
                zoomTowards(box, w, h, crop, now)
            } else if (trackShown && now - lastSeenAt > 600) {
                trackShown = false
                main.post { if (g == generation && !paused) listener.onTrack(null) }
            }
        } catch (_: Exception) {
            // A bad frame must never take the app down.
        } finally {
            image.close()
        }
    }

    /**
     * A QR code that is found but too small in the picture is zoomed in on (so it can be read from where
     * the user stands); one that fills the picture to the edges is eased back out.
     */
    private fun zoomTowards(box: FloatArray, w: Int, h: Int, crop: IntArray, now: Long) {
        if (!autoZoom || now < manualUntil || now - lastZoomDecision < 400) return
        if (Math.abs(zoomTarget - zoom) > 0.05f) return // still moving from the last decision
        val side = maxOf(box[2] - box[0], box[3] - box[1])
        val shown = minOf(crop[2], crop[3]).toFloat()
        if (side <= 0f || shown <= 0f) return
        val ratio = side / shown
        val wanted = when {
            ratio < 0.28f -> zoom * (0.5f / ratio)
            ratio > 0.9f && zoom > 1f -> zoom * (0.7f / ratio)
            else -> return
        }
        val t = wanted.coerceIn(1f, minOf(maxZoom, 4f))
        if (Math.abs(t - zoom) < zoom * 0.08f) return
        lastZoomDecision = now
        zoomTarget = t
        if (t <= 1.02f) {
            cxTarget = 0.5f; cyTarget = 0.5f
        } else {
            val c = frameToSensor((box[0] + box[2]) / 2f, (box[1] + box[3]) / 2f, w, h)
            if (c != null) { cxTarget = c[0].coerceIn(0f, 1f); cyTarget = c[1].coerceIn(0f, 1f) }
        }
        autoZoomed = t > 1.02f
        kickZoom()
    }

    private fun zoomOutIfCodeGone(now: Long) {
        if (autoZoomed && zoom > 1.02f && now > manualUntil && now - lastSeenAt > 2500) {
            zoomTarget = 1f
            cxTarget = 0.5f; cyTarget = 0.5f
            autoZoomed = false
            kickZoom()
        }
    }

    // ---- tap to focus (camera thread) ----

    private fun focusOnCameraThread(vx: Float, vy: Float) {
        val s = session ?: return
        val b = request ?: return
        val a = activeRect ?: return
        val size = previewSize ?: return
        if (maxAfRegions <= 0) return
        val w = size.width
        val h = size.height
        val f = FloatArray(2)
        geometry(w, h).viewToFrame(vx, vy, f)
        val c = frameToSensor(f[0].coerceIn(0f, w.toFloat()), f[1].coerceIn(0f, h.toFloat()), w, h) ?: return
        val half = (a.width() * 0.07f).toInt()
        val x = (a.left + c[0] * a.width()).toInt()
        val y = (a.top + c[1] * a.height()).toInt()
        val area = Rect(
            (x - half).coerceAtLeast(a.left), (y - half).coerceAtLeast(a.top),
            (x + half).coerceAtMost(a.right - 1), (y + half).coerceAtMost(a.bottom - 1)
        )
        if (area.width() <= 0 || area.height() <= 0) return
        try {
            val region = arrayOf(MeteringRectangle(area, MeteringRectangle.METERING_WEIGHT_MAX - 1))
            b.set(CaptureRequest.CONTROL_AF_REGIONS, region)
            b.set(CaptureRequest.CONTROL_AE_REGIONS, region)
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            s.capture(b.build(), null, handler)
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
            applyRequest()
            handler?.removeCallbacks(clearFocus)
            handler?.postDelayed(clearFocus, 3000)
        } catch (_: Exception) {
            // Focus is a nicety: ignore devices that refuse it.
        }
    }

    private fun releaseFocusOnCameraThread() {
        val s = session ?: return
        val b = request ?: return
        try {
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
            s.capture(b.build(), null, handler)
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
            b.set(CaptureRequest.CONTROL_AF_REGIONS, null)
            b.set(CaptureRequest.CONTROL_AE_REGIONS, null)
            applyRequest()
        } catch (_: Exception) {
        }
    }

    private fun releaseStreams() {
        handler?.removeCallbacks(zoomStep)
        handler?.removeCallbacks(clearFocus)
        animating = false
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
        val g = geometry(size.width, size.height)
        val m = Matrix()
        m.setScale(g.scale * g.uprightW / vw, g.scale * g.uprightH / vh, vw / 2f, vh / 2f)
        view.setTransform(m)
    }
}
