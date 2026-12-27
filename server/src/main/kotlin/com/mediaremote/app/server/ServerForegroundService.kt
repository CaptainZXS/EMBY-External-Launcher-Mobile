package com.mediaremote.app.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.mediaremote.app.LauncherActivity
import com.mediaremote.app.R

/** Foreground service keeping the standalone server alive when the app is backgrounded. */
class ServerForegroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "standalone_media_server"
        private const val NOTIFICATION_ID = 8098
        const val ACTION_START = "com.mediaremote.app.server.START"
        const val ACTION_STOP = "com.mediaremote.app.server.STOP"

        fun isInitialized(context: Context): Boolean = ServerManager.get(context).config.initialized

        fun start(context: Context) {
            if (!isInitialized(context)) return
            val intent = Intent(context, ServerForegroundService::class.java).setAction(ACTION_START)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (_: Exception) {
                // Android 12+ background-start restrictions can reject a
                // foreground-service start when the app is not visible. The
                // engine still runs in-process; the service is retried from the
                // dashboard/activity when the user next opens the app.
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ServerForegroundService::class.java).setAction(ACTION_STOP)
            try {
                context.startService(intent)
            } catch (_: Exception) { /* app not allowed to start service from background */ }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        Thread {
            try { ServerManager.get(this).start() } catch (_: Exception) { }
        }.apply { isDaemon = true; name = "standalone-server-start" }.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                ServerManager.get(this).stop()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
                else @Suppress("DEPRECATION") stopForeground(true)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                Thread {
                    try { ServerManager.get(this).start() } catch (_: Exception) { }
                }.apply { isDaemon = true; name = "standalone-server-ensure" }.start()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        ServerManager.get(this).stop()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, "Media Server", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Standalone media server is running on the local network"
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val manager = ServerManager.get(this)
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, LauncherActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, ServerForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setContentTitle("Media server running")
            .setContentText("${manager.config.serverName} · ${manager.baseUrl}")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop server", stop)
            .build()
    }
}
