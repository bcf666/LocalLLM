package com.local.llm.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.local.llm.MainActivity
import com.local.llm.R
import com.local.llm.di.ServiceLocator

/**
 * Foreground service that keeps the process (and the loaded model) alive while
 * the local OpenAI-compatible API is enabled.
 *
 * The service is best-effort: if the OS refuses the foreground start (some
 * Android 15+/OEM builds restrict specific FGS types), the HTTP listener is
 * still started in-process so the API works while the app stays alive.
 */
class LocalServerService : Service() {

    /** Only tear down the listener when the stop was intentional. */
    private var stopServerOnDestroy = true

    override fun onCreate() {
        super.onCreate()
        runCatching { ensureChannel() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServerOnDestroy = true
            LocalApiServer.stop()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        val prefs = ServiceLocator.prefs()
        val requested = intent?.getIntExtra(EXTRA_PORT, -1) ?: -1
        val port = if (requested in 1024..65535) requested else prefs.serverPort
        prefs.serverPort = port

        stopServerOnDestroy = true

        val foreground = try {
            startForegroundCompat(port)
            true
        } catch (t: Throwable) {
            // ForegroundServiceStartNotAllowedException / SecurityException on
            // newer Android builds: fall through and serve without the FGS.
            false
        }

        // Non-blocking: LocalApiServer binds the socket on its own background thread.
        LocalApiServer.start(port)

        if (!foreground) {
            // Cannot hold a foreground slot: release the service but keep serving
            // for as long as the app process is alive.
            stopServerOnDestroy = false
            runCatching { stopForegroundCompat() }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (stopServerOnDestroy && LocalApiServer.isRunning) LocalApiServer.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(port: Int) {
        val notification = buildNotification(port)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // specialUse has no 6h/day cap (dataSync does on Android 15+) and is
            // the right category for a long-running local HTTP server.
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "本地 API 服务",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "在后台保持本地 OpenAI 兼容接口运行"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(port: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LocalServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setContentTitle("LocalLLM 本地 API 服务")
            .setContentText("运行中 · http://127.0.0.1:$port/v1")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, "停止", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "localllm_server"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "com.local.llm.action.STOP_SERVER"
        const val EXTRA_PORT = "port"

        fun start(context: Context, port: Int) {
            val intent = Intent(context, LocalServerService::class.java).putExtra(EXTRA_PORT, port)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, LocalServerService::class.java)) }
        }
    }
}
