package com.boss.spatial3d

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Date

/**
 * Universal Lockscreen Overlay Service:
 * Uses a direct non-touchable WindowManager TYPE_APPLICATION_OVERLAY view instead of launching
 * a background Activity, bypassing Android 10-16 / OxygenOS / OneUI / HyperOS Background Activity
 * Launch (BAL) blocks and never interfering with in-display fingerprint sensors or swipe-to-unlock.
 */
class LockOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: ImageView? = null
    private var screenReceiver: BroadcastReceiver? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (overlayView != null) {
                renderOverlayFrame()
                val isLive = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                    .getBoolean("use_video_bg", false)
                val cfg = ClockConfig.load(this@LockOverlayService, isLive)
                val interval = if (ClockStyleRenderer.needsSecondTicks(cfg.style)) 1000L else 15_000L
                mainHandler.postDelayed(this, interval)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        startForegroundSafe()
        registerLockReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isEnabled(this)) {
            removeOverlay()
            stopSelf()
            return START_NOT_STICKY
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (km?.isKeyguardLocked == true && pm?.isInteractive == true) {
            showOverlay()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        removeOverlay()
        screenReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        screenReceiver = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafe() {
        val channelId = "spatial3d_lock_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                channelId,
                "Lockscreen Overlay",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Keeps Spatial3D clock cleanly above native lockscreen clock"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this, 202, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Spatial3D Lock Overlay")
            .setContentText("Active above native lockscreen clock")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(pi)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(2049, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(2049, notification)
        }
    }

    private fun registerLockReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_TICK)
        }
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                        if (isEnabled(ctx) && km?.isKeyguardLocked == true) {
                            showOverlay()
                        }
                    }
                    Intent.ACTION_USER_PRESENT,
                    Intent.ACTION_SCREEN_OFF -> {
                        removeOverlay()
                    }
                    Intent.ACTION_TIME_TICK -> {
                        if (overlayView != null) renderOverlayFrame()
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(screenReceiver, filter)
        }
    }

    private fun showOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) return
        if (overlayView != null) {
            renderOverlayFrame()
            return
        }
        val wm = windowManager ?: return
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.TRANSPARENT)
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY
        }

        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            wm.addView(iv, lp)
            overlayView = iv
            renderOverlayFrame()
            mainHandler.removeCallbacks(tickRunnable)
            mainHandler.postDelayed(tickRunnable, 15_000L)
        } catch (_: Throwable) {
            overlayView = null
        }
    }

    private fun removeOverlay() {
        mainHandler.removeCallbacks(tickRunnable)
        val v = overlayView ?: return
        overlayView = null
        try {
            windowManager?.removeViewImmediate(v)
        } catch (_: Throwable) {
            try { windowManager?.removeView(v) } catch (_: Throwable) {}
        }
    }

    private fun renderOverlayFrame() {
        val iv = overlayView ?: return
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceIn(480, 1440)
        val h = dm.heightPixels.coerceIn(800, 3200)
        val prefs = getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
        val isLive = prefs.getBoolean("use_video_bg", false)
        val cfg = ClockConfig.load(this, isLive)
        val lockTexts = CustomTextStore.load(this, if (isLive) "live_lock" else "lock")

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Draw wallpaper base if static so native lockscreen clock underneath is cleanly covered
        val photoFile = File(filesDir, if (isLive) "lock_video_photo.png" else "photo.png")
        val depthFile = File(filesDir, if (isLive) "lock_video_depth.png" else "depth.png")
        val photoBmp = if (photoFile.exists()) decodeScaled(photoFile, w, h) else null
        if (photoBmp != null) {
            drawCenterCrop(canvas, photoBmp, w, h)
        }

        // Draw Behind-Subject Clock & Custom Text
        ClockStyleRenderer.drawLayer(canvas, w, h, cfg, behindPass = true, now = Date(), context = this, textItems = lockTexts)

        // Composite Subject Cutout over Behind-Subject Clock if Depth Effect is enabled
        val depthOn = if (isLive) prefs.getBoolean("live_depth_effect_enabled", false) else prefs.getBoolean("depth_effect_enabled", true)
        if (depthOn && photoBmp != null && depthFile.exists()) {
            val maskBmp = decodeScaled(depthFile, photoBmp.width, photoBmp.height)
            if (maskBmp != null) {
                val fg = applyAlphaMask(photoBmp, maskBmp)
                drawCenterCrop(canvas, fg, w, h)
                fg.recycle()
                maskBmp.recycle()
            }
        }
        photoBmp?.recycle()

        // Draw In-Front Clock & Custom Text
        ClockStyleRenderer.drawLayer(canvas, w, h, cfg, behindPass = false, now = Date(), context = this, textItems = lockTexts)

        iv.setImageBitmap(out)
    }

    private fun decodeScaled(file: File, reqW: Int, reqH: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while (opts.outWidth / (sample * 2) >= reqW && opts.outHeight / (sample * 2) >= reqH) sample *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } catch (_: Throwable) {
            null
        }
    }

    private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dstW: Int, dstH: Int) {
        val scale = maxOf(dstW.toFloat() / bmp.width, dstH.toFloat() / bmp.height)
        val sw = bmp.width * scale
        val sh = bmp.height * scale
        val left = (dstW - sw) * 0.5f
        val top = (dstH - sh) * 0.5f
        canvas.drawBitmap(bmp, null, android.graphics.RectF(left, top, left + sw, top + sh), null)
    }

    private fun applyAlphaMask(photo: Bitmap, mask: Bitmap): Bitmap {
        val w = photo.width
        val h = photo.height
        val scaledMask = if (mask.width != w || mask.height != h) Bitmap.createScaledBitmap(mask, w, h, true) else mask
        val pPx = IntArray(w * h)
        val mPx = IntArray(w * h)
        photo.getPixels(pPx, 0, w, 0, 0, w, h)
        scaledMask.getPixels(mPx, 0, w, 0, 0, w, h)
        if (scaledMask !== mask) scaledMask.recycle()
        for (i in pPx.indices) {
            val a = (mPx[i] shr 16) and 0xFF
            pPx[i] = (pPx[i] and 0x00FFFFFF) or (a shl 24)
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pPx, 0, w, 0, 0, w, h)
        }
    }

    companion object {
        private const val KEY_ENABLED = "lock_overlay_enabled"

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, enabled).apply()
            val svcIntent = Intent(context, LockOverlayService::class.java)
            if (enabled) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)) {
                    try { ContextCompat.startForegroundService(context, svcIntent) } catch (_: Throwable) {}
                }
            } else {
                try { context.stopService(svcIntent) } catch (_: Throwable) {}
            }
        }
    }
}
