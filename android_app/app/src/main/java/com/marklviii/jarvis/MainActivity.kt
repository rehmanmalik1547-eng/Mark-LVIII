package com.marklviii.jarvis

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(this))
            }

            val py = Python.getInstance()
            val bridge = py.getModule("android_bridge")
            val status = bridge.callAttr("health_check").toString()

            val webView = WebView(this)
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript(
                        "document.querySelector('.status').textContent = '$status';",
                        null
                    )
                }
            }

            setContentView(webView)
            webView.loadUrl("file:///android_asset/index.html")

        } catch (e: Exception) {
            Toast.makeText(
                this,
                "JARVIS startup error: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
