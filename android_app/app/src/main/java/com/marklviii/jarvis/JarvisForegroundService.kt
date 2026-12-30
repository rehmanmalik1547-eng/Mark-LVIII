package com.marklviii.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

class JarvisForegroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "jarvis_background"
        private const val NOTIFICATION_ID = 8108
        private const val ACTION_STOP = "com.marklviii.jarvis.STOP_SERVICE"

        fun start(context: Context) {
            context.startForegroundService(
                Intent(context, JarvisForegroundService::class.java)
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "JARVIS Background Service",
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = "Keeps JARVIS available in the background"
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val stopIntent = Intent(this, JarvisForegroundService::class.java)
        stopIntent.action = ACTION_STOP
        val stopPending = PendingIntent.getService(
            this, 8109, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("JARVIS MARK-LVIII")
            .setContentText("Background service is active")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "STOP JARVIS", stopPending)
            .build()

        startForeground(NOTIFICATION_ID, notification)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
