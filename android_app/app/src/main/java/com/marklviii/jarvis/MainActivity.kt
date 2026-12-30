package com.marklviii.jarvis

import android.app.Activity
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var bridge: com.chaquo.python.PyObject
    private lateinit var webView: WebView

    private val prefs by lazy {
        getSharedPreferences("jarvis_secure", MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    inner class JarvisInterface {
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
        fun getStatus(): String {
            return try { bridge.callAttr("get_agent_status").toString() }
            catch (e: Exception) { "Status error: ${e.message}" }
        }
    }
}
