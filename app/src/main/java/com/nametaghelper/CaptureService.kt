package com.nametaghelper

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast

/**
 * Captures the screen, finds name tags and draws red boxes on a transparent overlay.
 * Only looks at the screen image; it never touches the game itself.
 */
class CaptureService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "stop"
        private const val CHANNEL = "capture"
        private const val NOTIF_ID = 1

        @Volatile
        var running = false
    }

    private lateinit var wm: WindowManager
    private var projection: MediaProjection? = null
    private var vDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var overlay: OverlayView? = null
    private var detector: TagDetector? = null
    private val tracker = BoxTracker()
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var bmp: Bitmap? = null
    private var lastMs = 0L
    private var capW = 0
    private var capH = 0
    private var dpi = 0

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        startAsForeground()
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else
            intent.getParcelableExtra(EXTRA_DATA)
        if (data == null || code != Activity.RESULT_OK) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            start(code, data)
        } catch (t: Throwable) {
            Toast.makeText(this, "Could not start: " + t.message, Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Name tag highlight", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Name tag highlight is running")
            .setContentText("Tap Stop to turn it off")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_delete), "Stop", stop
                ).build()
            )
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun start(code: Int, data: Intent) {
        thread = HandlerThread("tag-detect")
        thread.start()
        handler = Handler(thread.looper)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        detector = TagDetector(this)
        addOverlay()

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mpm.getMediaProjection(code, data)
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, handler)

        computeSize()
        val r = newReader()
        vDisplay = p.createVirtualDisplay(
            "tag-capture", capW, capH, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler
        )
        running = true
    }

    private fun addOverlay() {
        val v = OverlayView(this)
        overlay = v
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        wm.addView(v, lp)
    }

    private fun computeSize() {
        val b = wm.maximumWindowMetrics.bounds
        val longSide = maxOf(b.width(), b.height()).toFloat()
        val s = minOf(1f, Cfg.CAPTURE_LONG_SIDE / longSide)
        capW = maxOf(2, (b.width() * s).toInt() and 1.inv())
        capH = maxOf(2, (b.height() * s).toInt() and 1.inv())
        dpi = resources.displayMetrics.densityDpi
    }

    private fun newReader(): ImageReader {
        val r = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        r.setOnImageAvailableListener({ rd -> onFrame(rd) }, handler)
        reader = r
        return r
    }

    private fun onFrame(rd: ImageReader) {
        val img = try {
            rd.acquireLatestImage()
        } catch (e: Exception) {
            null
        }
        if (img == null) return
        try {
            val now = SystemClock.uptimeMillis()
            if (now - lastMs < Cfg.MIN_FRAME_MS) return
            lastMs = now
            val det = detector ?: return

            val plane = img.planes[0]
            val bw = plane.rowStride / plane.pixelStride
            var b = bmp
            if (b == null || b.width != bw || b.height != img.height) {
                b?.recycle()
                b = Bitmap.createBitmap(bw, img.height, Bitmap.Config.ARGB_8888)
                bmp = b
            }
            plane.buffer.rewind()
            b!!.copyPixelsFromBuffer(plane.buffer)

            val sw = img.width
            val sh = img.height
            val dets = det.detect(b, sw, sh, Cfg.BASE_CONF)

            val kept = ArrayList<RectF>()
            for (d in dets) {
                val cx = d.box.centerX() / sw
                val cy = d.box.centerY() / sh
                val need = if (Cfg.inHud(cx, cy)) Cfg.HUD_CONF else Cfg.BASE_CONF
                if (d.conf >= need) kept.add(d.box)
            }
            val tracked = tracker.update(kept)

            val ov = overlay
            val vw = if (ov != null && ov.width > 0) ov.width else sw
            val vh = if (ov != null && ov.height > 0) ov.height else sh
            val kx = vw.toFloat() / sw
            val ky = vh.toFloat() / sh
            val mapped = tracked.map { RectF(it.left * kx, it.top * ky, it.right * kx, it.bottom * ky) }
            ov?.setBoxes(mapped)
        } finally {
            img.close()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!running) return
        handler.post {
            try {
                computeSize()
                val old = reader
                val r = newReader()
                vDisplay?.resize(capW, capH, dpi)
                vDisplay?.surface = r.surface
                old?.close()
                bmp = null
                tracker.clear()
            } catch (e: Throwable) {
                // keep running with the old size
            }
        }
    }

    override fun onDestroy() {
        running = false
        try { vDisplay?.release() } catch (e: Throwable) {}
        try { reader?.close() } catch (e: Throwable) {}
        try { projection?.stop() } catch (e: Throwable) {}
        try { overlay?.let { wm.removeView(it) } } catch (e: Throwable) {}
        try { detector?.close() } catch (e: Throwable) {}
        try { thread.quitSafely() } catch (e: Throwable) {}
        super.onDestroy()
    }
}
