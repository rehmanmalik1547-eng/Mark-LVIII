package com.marklviii.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class WakeWordService : Service() {

    companion object {
        const val ACTION_WAKE_WORD = "com.marklviii.jarvis.WAKE_WORD"
        const val ACTION_STOP = "com.marklviii.jarvis.STOP_WAKE_WORD"
        private const val CHANNEL_ID = "jarvis_wake_word"
        private const val NOTIFICATION_ID = 8110

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, WakeWordService::class.java).apply {
                    action = ACTION_STOP
                }
            )
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var wakeDetected = false

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "JARVIS Wake Word",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Microphone listening for Hey JARVIS"
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopListening()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS Wake Word Active")
            .setContentText("Listening for Hey JARVIS")
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_media_pause,
                "STOP LISTENING",
                PendingIntent.getService(
                    this,
                    8111,
                    Intent(this, WakeWordService::class.java).apply {
                        action = ACTION_STOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()

        startForeground(NOTIFICATION_ID, notification)
        wakeDetected = false
        startListening()
        return START_STICKY
    }

    private fun startListening() {
        if (wakeDetected || listening) return

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            handler.postDelayed({ startListening() }, 5000)
            return
        }

        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        listening = false
                    }
                    override fun onError(error: Int) {
                        listening = false
                        if (!wakeDetected) {
                            handler.postDelayed({ startListening() }, 1200)
                        }
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        listening = false
                        val phrases = results?.getStringArrayList(
                            SpeechRecognizer.RESULTS_RECOGNITION
                        ).orEmpty()

                        val detected = phrases.any {
                            val phrase = it.lowercase()
                                .replace(Regex("[^a-z ]"), " ")
                                .replace(Regex("\\s+"), " ")
                                .trim()
                            phrase.contains("hey jarvis") ||
                                phrase.contains("okay jarvis") ||
                                phrase == "jarvis"
                        }

                        if (detected) {
                            wakeDetected = true
                            recognizer?.destroy()
                            recognizer = null
                            sendBroadcast(
                                Intent(ACTION_WAKE_WORD).setPackage(packageName)
                            )
                        } else {
                            handler.postDelayed({ startListening() }, 500)
                        }
                    }
                    override fun onPartialResults(partialResults: android.os.Bundle?) {}
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                })
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            }

            listening = true
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            listening = false
            handler.postDelayed({ startListening() }, 2000)
        }
    }

    private fun stopListening() {
        wakeDetected = true
        handler.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
        listening = false
    }

    override fun onDestroy() {
        stopListening()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
