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
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat

class LockOverlayService : Service() {

    private var screenReceiver: BroadcastReceiver? = null
    private val handler = Handler(Looper.getMainLooper())
    private var pendingCheckRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundSafe()
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isEnabled(this) || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        pendingCheckRunnable?.let { handler.removeCallbacks(it) }
        screenReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        screenReceiver = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafe() {
        val channelId = "spatial3d_lock_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                channelId,
                "Lockscreen Overlay",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Keeps Spatial3D overlay active above the native lockscreen clock"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this, 102, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Spatial3D Lock Overlay Active")
            .setContentText("Overlaying 3D wallpaper above native lockscreen clock")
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

    private fun registerScreenReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (!isEnabled(ctx) || !Settings.canDrawOverlays(ctx)) return
                if (!DepthGenerator.hasAnyWallpaper(ctx)) return

                pendingCheckRunnable?.let { handler.removeCallbacks(it) }

                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        // Launch immediately AND re-verify after 350ms once Keyguard finishes locking
                        launchOverlay(ctx, fromScreenOff = true)
                        val r = Runnable {
                            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                            if (!pm.isInteractive && isEnabled(ctx)) {
                                launchOverlay(ctx, fromScreenOff = true)
                            }
                        }
                        pendingCheckRunnable = r
                        handler.postDelayed(r, 350L)
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                        if (km.isKeyguardLocked) {
                            launchOverlay(ctx, fromScreenOff = false)
                            // Second check at 140ms catches slow OEM Keyguard redraws that try to steal focus
                            val r = Runnable {
                                if (km.isKeyguardLocked && isEnabled(ctx) && !LockOverlayActivity.isActiveOnScreen) {
                                    launchOverlay(ctx, fromScreenOff = false)
                                }
                            }
                            pendingCheckRunnable = r
                            handler.postDelayed(r, 140L)
                        }
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        // Cancel any pending overlay re-launch on instant fingerprint unlock
                        pendingCheckRunnable?.let { handler.removeCallbacks(it) }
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

    private fun launchOverlay(ctx: Context, fromScreenOff: Boolean) {
        try {
            val i = Intent(ctx, LockOverlayActivity::class.java).apply {
                putExtra("from_screen_off", fromScreenOff)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            ctx.startActivity(i)
        } catch (_: Throwable) {}
    }

    companion object {
        private const val PREF_KEY = "lock_overlay_enabled"

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .getBoolean(PREF_KEY, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences("spatial_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_KEY, enabled).apply()
            sync(context)
        }

        fun sync(context: Context) {
            val shouldRun = isEnabled(context) && Settings.canDrawOverlays(context)
            val intent = Intent(context, LockOverlayService::class.java)
            if (shouldRun) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                } catch (_: Throwable) {}
            } else {
                try { context.stopService(intent) } catch (_: Throwable) {}
            }
        }
    }
}
