package com.marklviii.jarvis

import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import java.util.Locale
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import java.io.File
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

class MainActivity : Activity() {
    private val IMPORT_REQUEST = 8102
    private val VOICE_REQUEST = 8103
    private val AUDIO_PERMISSION_REQUEST = 8104
    private var voiceMode = "notification_reply"
    private val memoryDir by lazy {
        File(filesDir, "JarvisMemory").apply { mkdirs() }
    }
    private lateinit var bridge: com.chaquo.python.PyObject
    private lateinit var webView: WebView
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null

    private val prefs by lazy {
        getSharedPreferences("jarvis_secure", MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { status ->
            runOnUiThread {
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.language = Locale.getDefault()
                    pendingSpeech?.let {
                        tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
                        pendingSpeech = null
                    }
                }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001
            )
        }
        try {
            JarvisForegroundService.start(this)
            if (!Python.isStarted()) Python.start(AndroidPlatform(this))

            bridge = Python.getInstance().getModule("android_bridge")
            val status = bridge.callAttr("initialize", filesDir.absolutePath).toString()

            val savedKey = prefs.getString("gemini_api_key", "") ?: ""
            if (savedKey.isNotEmpty()) bridge.callAttr("configure_api_key", savedKey)

            webView = WebView(this)
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.addJavascriptInterface(JarvisInterface(), "Jarvis")
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript(
                        "document.querySelector('.status').textContent = ${JSONObject.quote(status)};",
                        null
                    )
                }
            }
            setContentView(webView)
            webView.loadUrl("file:///android_asset/index.html")
        } catch (e: Exception) {
            Toast.makeText(this, "JARVIS startup error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == VOICE_REQUEST) {
            if (resultCode == RESULT_OK) {
                val spoken = data?.getStringArrayListExtra(
                    RecognizerIntent.EXTRA_RESULTS
                )?.firstOrNull().orEmpty()

                if (voiceMode == "conversation") {
                    webView.evaluateJavascript(
                        "window.jarvisConversationInput(${JSONObject.quote(spoken)});",
                        null
                    )
                } else {
                    val reply = spoken.replace(
                        Regex("(?i)^(jarvis[,، ]*)?(send reply|reply karo|reply|respond|jawab do|jawab bhejo|جواب دو|جواب بھیجو)[,:، ]*"),
                        ""
                    ).trim()

                    val result = if (reply.isNotBlank()) {
                        JarvisNotificationRelay.replyToLatest(reply)
                    } else {
                        "No reply message recognized."
                    }
                    webView.evaluateJavascript(
                        "window.jarvisVoiceResult(${JSONObject.quote(result)});",
                        null
                    )
                }
            } else if (voiceMode == "conversation") {
                webView.evaluateJavascript(
                    "window.jarvisConversationInput('');", null
                )
            } else {
                webView.evaluateJavascript(
                    "window.jarvisVoiceResult('Voice recognition cancelled.');",
                    null
                )
            }
            voiceMode = "notification_reply"
            return
        }

        if (requestCode != IMPORT_REQUEST || resultCode != RESULT_OK) return

        val uris = mutableListOf<Uri>()
        data?.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
        }
        if (uris.isEmpty()) data?.data?.let { uris.add(it) }

        val imported = org.json.JSONArray()
        for (uri in uris) {
            try {
                val original = queryFileName(uri)
                val safeName = original.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val destination = File(memoryDir, "${System.currentTimeMillis()}_$safeName")
                contentResolver.openInputStream(uri)?.use { input ->
                    destination.outputStream().use { output -> input.copyTo(output) }
                }
                if (destination.exists() && destination.length() > 0) {
                    imported.put(destination.name)
                }
            } catch (_: Exception) {}
        }

        webView.evaluateJavascript(
            "window.dispatchEvent(new CustomEvent('jarvisFilesImported',{detail:$imported}));",
            null
        )
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    private fun launchVoiceRecognition() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(
                    RecognizerIntent.EXTRA_PROMPT,
                    if (voiceMode == "conversation") "Talk to JARVIS"
                    else "Speak your reply to JARVIS"
                )
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED, true)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED, true)
                }
            }
            startActivityForResult(intent, VOICE_REQUEST)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Speech recognition unavailable: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == AUDIO_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            ) {
                launchVoiceRecognition()
            } else {
                Toast.makeText(this, "Microphone permission denied.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun queryFileName(uri: Uri): String {
        var name = "imported_file"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index) ?: name
            }
        }
        return name
    }

    inner class JarvisInterface {
        @JavascriptInterface
        fun chooseFiles() {
            runOnUiThread {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                        "image/*", "video/*", "application/pdf",
                        "text/*", "application/msword",
                        "application/vnd.openxmlformats-officedocument"
                    ))
                }
                startActivityForResult(intent, IMPORT_REQUEST)
            }
        }

        @JavascriptInterface
        fun getMemoryFiles(): String {
            return try {
                memoryDir.mkdirs()
                val files = org.json.JSONArray()
                memoryDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.forEach {
                    files.put(it.name)
                }
                files.toString()
            } catch (e: Exception) {
                "[]"
            }
        }

        @JavascriptInterface
        fun saveApiKey(key: String): String {
            return try {
                val result = bridge.callAttr("configure_api_key", key).toString()
                if (result.startsWith("Gemini API key saved")) {
                    prefs.edit().putString("gemini_api_key", key.trim()).apply()
                }
                result
            } catch (e: Exception) { "API key error: ${e.message}" }
        }

        @JavascriptInterface
        fun runCodingTask(description: String, mode: String, folder: String, language: String, projectName: String): String {
            return try {
                bridge.callAttr("run_dev_agent", description, mode, folder, language, projectName).toString()
            } catch (e: Exception) { "Coding agent error: ${e.message}" }
        }

        @JavascriptInterface
        fun askMemory(question: String): String {
            return try {
                bridge.callAttr("ask_memory", question).toString()
            } catch (e: Exception) {
                "Memory error: ${e.message}"
            }
        }

        @JavascriptInterface
        fun getNotificationApps(): String {
            return try {
                val allowed = getSharedPreferences("jarvis_notification_prefs", MODE_PRIVATE)
                    .getStringSet("allowed_notification_packages", emptySet()) ?: emptySet()
                val result = org.json.JSONArray()
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val apps = packageManager.queryIntentActivities(launcherIntent, 0)
                    .distinctBy { it.activityInfo.packageName }
                    .filter { it.activityInfo.packageName != packageName }
                    .sortedBy { it.loadLabel(packageManager).toString().lowercase() }

                apps.forEach { info ->
                    val appPackage = info.activityInfo.packageName
                    val item = JSONObject()
                    item.put("packageName", appPackage)
                    item.put("name", info.loadLabel(packageManager).toString())
                    item.put("enabled", allowed.contains(appPackage))
                    result.put(item)
                }
                result.toString()
            } catch (e: Exception) {
                "[]"
            }
        }

        @JavascriptInterface
        fun setNotificationAppAllowed(appPackage: String, allowed: Boolean): String {
            return try {
                if (appPackage.isBlank() || appPackage == packageName ||
                    packageManager.getLaunchIntentForPackage(appPackage) == null) {
                    return "App not found or not supported."
                }
                val settings = getSharedPreferences("jarvis_notification_prefs", MODE_PRIVATE)
                val packages = settings.getStringSet("allowed_notification_packages", emptySet())
                    ?.toMutableSet() ?: mutableSetOf()

                if (allowed) packages.add(appPackage) else packages.remove(appPackage)
                settings.edit().putStringSet("allowed_notification_packages", packages).apply()

                if (allowed) "Notifications allowed for $appPackage."
                else "Notifications blocked for $appPackage."
            } catch (e: Exception) {
                "Permission setting error: ${e.message}"
            }
        }

        @JavascriptInterface
        fun openNotificationSettings() {
            runOnUiThread {
                try {
                    startActivity(
                        Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                    )
                } catch (e: Exception) {
                    Toast.makeText(
                        this@MainActivity,
                        "Cannot open notification settings: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        @JavascriptInterface
        fun isMicrophonePermissionGranted(): Boolean =
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED

        @JavascriptInterface
        fun startVoiceReply() {
            runOnUiThread {
                voiceMode = "notification_reply"
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO),
                        AUDIO_PERMISSION_REQUEST
                    )
                } else {
                    launchVoiceRecognition()
                }
            }
        }

        @JavascriptInterface
        fun startConversationVoice() {
            runOnUiThread {
                voiceMode = "conversation"
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO),
                        AUDIO_PERMISSION_REQUEST
                    )
                } else {
                    launchVoiceRecognition()
                }
            }
        }

        @JavascriptInterface
        fun replyToLatest(message: String): String {
            return JarvisNotificationRelay.replyToLatest(message)
        }

        @JavascriptInterface
        fun chatWithJARVIS(message: String): String {
            return try {
                bridge.callAttr("chat_with_jarvis", message).toString()
            } catch (e: Exception) {
                "JARVIS chat error: ${e.message}"
            }
        }


        @JavascriptInterface
        fun clearConversation(): String {
            return try {
                bridge.callAttr("clear_conversation").toString()
            } catch (e: Exception) {
                "JARVIS memory reset error: ${e.message}"
            }
        }

        @JavascriptInterface
        fun openApp(appPackage: String): String {
            return try {
                val intent = packageManager.getLaunchIntentForPackage(appPackage.trim())
                    ?: return "App not found or cannot be launched."
                startActivity(intent)
                "Opening app."
            } catch (e: Exception) {
                "Cannot open app: ${e.message}"
            }
        }

        @JavascriptInterface
        fun verifyPhoneStep(step: String, before: String, after: String): String {
            return try {
                bridge.callAttr("verify_phone_step", step, before, after).toString()
            } catch (e: Exception) {
                """{"verified":false,"reason":"${e.message}"}"""
            }
        }

        @JavascriptInterface
        fun planPhoneTask(task: String, screenContext: String): String {
            return try {
                bridge.callAttr("plan_phone_task", task, screenContext).toString()
            } catch (e: Exception) {
                """{"error":"Planner error: ${e.message}"}"""
            }
        }

        @JavascriptInterface
        fun isNotificationAccessEnabled(): Boolean {
            val enabled = android.provider.Settings.Secure.getString(
                contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val component = android.content.ComponentName(
                this@MainActivity,
                JarvisNotificationListener::class.java
            ).flattenToString()
            return enabled.split(":").any { it.equals(component, true) }
        }

        @JavascriptInterface
        fun isAccessibilityEnabled(): Boolean =
            JarvisAccessibilityService.isEnabled()

        @JavascriptInterface
        fun openAccessibilitySettings() {
            runOnUiThread {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        @JavascriptInterface
        fun screenSnapshot(): String =
            JarvisAccessibilityService.screenSnapshot()

        @JavascriptInterface
        fun clickScreenText(query: String): String =
            JarvisAccessibilityService.clickText(query)

        @JavascriptInterface
        fun typeScreenText(query: String, value: String): String =
            JarvisAccessibilityService.enterText(query, value)

        @JavascriptInterface
        fun scrollScreen(forward: Boolean): String =
            JarvisAccessibilityService.scrollScreen(forward)

        @JavascriptInterface
        fun swipeScreen(direction: String): String {
            val w = resources.displayMetrics.widthPixels.toFloat()
            val h = resources.displayMetrics.heightPixels.toFloat()
            val x = w / 2
            val y = h / 2
            return when (direction.lowercase()) {
                "left" -> JarvisAccessibilityService.swipe(w * 0.8f, y, w * 0.2f, y, 350)
                "right" -> JarvisAccessibilityService.swipe(w * 0.2f, y, w * 0.8f, y, 350)
                "up" -> JarvisAccessibilityService.swipe(x, h * 0.8f, x, h * 0.2f, 350)
                "down" -> JarvisAccessibilityService.swipe(x, h * 0.2f, x, h * 0.8f, 350)
                else -> "Invalid swipe direction."
            }
        }

        @JavascriptInterface
        fun phoneBack(): String = JarvisAccessibilityService.back()

        @JavascriptInterface
        fun phoneHome(): String = JarvisAccessibilityService.home()

        @JavascriptInterface
        fun isTtsReady(): Boolean = ttsReady

        @JavascriptInterface
        fun speakText(text: String): String {
            val message = text.take(4000)
            runOnUiThread {
                if (ttsReady) {
                    tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
                } else {
                    pendingSpeech = message
                }
            }
            return "Speech requested"
        }

        @JavascriptInterface
        fun getStatus(): String {
            return try { bridge.callAttr("get_agent_status").toString() }
            catch (e: Exception) { "Status error: ${e.message}" }
        }
    }
}
