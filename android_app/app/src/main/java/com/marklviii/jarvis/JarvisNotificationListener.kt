package com.marklviii.jarvis

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.PowerManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import java.util.Locale

object JarvisNotificationRelay {
    @Volatile private var latestReplyIntent: PendingIntent? = null
    @Volatile private var latestRemoteInputs: Array<RemoteInput>? = null
    @Volatile private var latestNotificationKey: String? = null

    @Synchronized
    fun rememberReply(key: String, intent: PendingIntent?, inputs: Array<RemoteInput>?) {
        if (intent == null || inputs.isNullOrEmpty()) return
        latestNotificationKey = key
        latestReplyIntent = intent
        latestRemoteInputs = inputs
    }

    @Synchronized
    fun clearReply(key: String) {
        if (latestNotificationKey == key) {
            latestNotificationKey = null
            latestReplyIntent = null
            latestRemoteInputs = null
        }
    }

    @Synchronized
    fun replyToLatest(message: String): String {
        val pendingIntent = latestReplyIntent
            ?: return "No supported reply action is available."
        val remoteInputs = latestRemoteInputs
            ?: return "No supported reply field is available."
        if (message.isBlank()) return "Reply message is empty."

        return try {
            val fillInIntent = android.content.Intent()
            val results = Bundle()
            remoteInputs.forEach {
                results.putCharSequence(it.resultKey, message)
            }
            RemoteInput.addResultsToIntent(remoteInputs, fillInIntent, results)
            pendingIntent.send(null, 0, fillInIntent)
            "Reply action sent."
        } catch (e: Exception) {
            "Reply failed: ${e.message}"
        }
    }
}

class JarvisNotificationListener : NotificationListenerService() {
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var pendingAnnouncement: String? = null
    private val recentlyAnnounced = LinkedHashSet<String>()
    private val awarenessReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val powerManager = getSystemService(POWER_SERVICE) as PowerManager
            val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

            if (powerManager.isInteractive ||
                audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
                textToSpeech?.stop()
            }
        }
    }

    private var awarenessReceiverRegistered = false


    override fun onCreate() {
        super.onCreate()

        val awarenessFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(awarenessReceiver, awarenessFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(awarenessReceiver, awarenessFilter)
        }
        awarenessReceiverRegistered = true
        textToSpeech = TextToSpeech(applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                textToSpeech?.language = Locale.getDefault()
                val pending = pendingAnnouncement
                pendingAnnouncement = null
                if (pending != null) speak(pending)
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return

        val allowedPackages = getSharedPreferences(
            "jarvis_notification_prefs",
            MODE_PRIVATE
        ).getStringSet("allowed_notification_packages", emptySet()) ?: emptySet()

        if (!allowedPackages.contains(sbn.packageName)) {
            return
        }

        val notification = sbn.notification ?: run {
            return
        }

        val extras = notification.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)
            ?.toString()?.trim().orEmpty()

        val text = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()

        if (title.isBlank() && text.isBlank()) return

        val dedupeKey = "${sbn.key}:${sbn.postTime}"
        synchronized(recentlyAnnounced) {
            if (!recentlyAnnounced.add(dedupeKey)) return
            while (recentlyAnnounced.size > 100) {
                recentlyAnnounced.remove(recentlyAnnounced.first())
            }
        }

        val appName = try {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            sbn.packageName
        }

        val replyAction = notification.actions
            ?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }

        JarvisNotificationRelay.rememberReply(
            sbn.key,
            replyAction?.actionIntent,
            replyAction?.remoteInputs
        )

        val announcement = if (notification.category == Notification.CATEGORY_CALL) {
            "Incoming call notification from $appName. ${title.ifBlank { text }}"
        } else {
            "New notification from $appName. ${title.ifBlank { appName }}. $text"
        }

        speak(announcement)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        JarvisNotificationRelay.clearReply(sbn.key)
    }

    private fun speak(message: String) {
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        // Announce only when the screen is off and sound mode is normal.
        if (powerManager.isInteractive) return
        if (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) return

        if (!ttsReady) {
            pendingAnnouncement = message
            return
        }

        textToSpeech?.speak(
            message,
            TextToSpeech.QUEUE_ADD,
            null,
            "jarvis-${System.currentTimeMillis()}"
        )
    }

    override fun onDestroy() {
        if (awarenessReceiverRegistered) {
            unregisterReceiver(awarenessReceiver)
            awarenessReceiverRegistered = false
        }
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }
}
