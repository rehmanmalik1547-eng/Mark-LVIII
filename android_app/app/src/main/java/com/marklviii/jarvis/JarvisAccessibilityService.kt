package com.marklviii.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null

        fun screenSnapshot(): String {
            val service = instance ?: return """{"error":"Accessibility service is not enabled"}"""
            if (Looper.myLooper() == Looper.getMainLooper()) return service.snapshot()
            val result = AtomicReference<String>("""{"error":"Screen read timed out"}""")
            val latch = CountDownLatch(1)
            service.mainHandler.post {
                try { result.set(service.snapshot()) }
                finally { latch.countDown() }
            }
            latch.await(3, TimeUnit.SECONDS)
            return result.get()
        }

        fun clickText(query: String): String {
            val service = instance ?: return "Accessibility service is not enabled."
            service.mainHandler.post { service.findAndClick(query) }
            return "Click action requested for: $query"
        }

        fun enterText(query: String, value: String): String {
            val service = instance ?: return "Accessibility service is not enabled."
            service.mainHandler.post { service.findAndSetText(query, value) }
            return "Text entry requested."
        }

        fun scrollScreen(forward: Boolean): String {
            val service = instance ?: return "Accessibility service is not enabled."
            service.mainHandler.post { service.scroll(forward) }
            return "Scroll action requested."
        }

        fun back(): String {
            val service = instance ?: return "Accessibility service is not enabled."
            service.mainHandler.post {
                service.performGlobalAction(GLOBAL_ACTION_BACK)
            }
            return "Back action requested."
        }

        fun home(): String {
            val service = instance ?: return "Accessibility service is not enabled."
            service.mainHandler.post {
                service.performGlobalAction(GLOBAL_ACTION_HOME)
            }
            return "Home action requested."
        }

        fun tap(x: Float, y: Float): String {
            val service = instance ?: return "Accessibility service is not enabled."
            service.mainHandler.post { service.performTap(x, y) }
            return "Tap action requested."
        }

        fun swipe(
            startX: Float,
            startY: Float,
            endX: Float,
            endY: Float,
            duration: Long
        ): String {
            val service = instance ?: return "Accessibility service is not enabled."
            service.mainHandler.post {
                service.performSwipe(startX, startY, endX, endY, duration)
            }
            return "Swipe action requested."
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen information is read only when JARVIS requests it.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun snapshot(): String {
        val root = rootInActiveWindow
            ?: return """{"error":"No active screen available"}"""

        val result = JSONObject()
        val elements = JSONArray()
        result.put("package", root.packageName?.toString() ?: "")
        result.put("window", root.className?.toString() ?: "")

        collectNodes(root, elements, 0)
        result.put("elements", elements)
        return result.toString()
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        output: JSONArray,
        depth: Int
    ) {
        if (depth > 20 || output.length() >= 150) return

        val text = node.text?.toString().orEmpty()
        val description = node.contentDescription?.toString().orEmpty()
        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        if (text.isNotBlank() || description.isNotBlank() ||
            node.isClickable || node.isEditable || node.isScrollable
        ) {
            val item = JSONObject()
            item.put("text", text)
            item.put("description", description)
            item.put("class", node.className?.toString() ?: "")
            item.put("clickable", node.isClickable)
            item.put("editable", node.isEditable)
            item.put("scrollable", node.isScrollable)
            item.put("bounds", JSONArray().apply {
                put(bounds.left)
                put(bounds.top)
                put(bounds.right)
                put(bounds.bottom)
            })
            output.put(item)
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, output, depth + 1)
            child.recycle()
        }
    }

    private fun findAndClick(query: String) {
        val root = rootInActiveWindow ?: return
        try {
            val target = findNode(root, query) ?: return
            var clickable: AccessibilityNodeInfo? = target
            while (clickable != null && !clickable.isClickable) {
                clickable = clickable.parent
            }
            clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } finally {
            root.recycle()
        }
    }

    private fun findAndSetText(query: String, value: String) {
        val root = rootInActiveWindow ?: return
        try {
            val target = findNode(root, query) ?: return
            if (target.isEditable) {
                val arguments = android.os.Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        value
                    )
                }
                target.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    arguments
                )
            }
        } finally {
            root.recycle()
        }
    }

    private fun findNode(
        node: AccessibilityNodeInfo,
        query: String
    ): AccessibilityNodeInfo? {
        val q = query.trim()
        val text = node.text?.toString().orEmpty()
        val description = node.contentDescription?.toString().orEmpty()

        if (text.contains(q, ignoreCase = true) ||
            description.contains(q, ignoreCase = true)
        ) return node

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNode(child, q)
            if (found != null) return found
            child.recycle()
        }
        return null
    }

    private fun scroll(forward: Boolean) {
        val root = rootInActiveWindow ?: return
        try {
            val target = findScrollable(root) ?: root
            target.performAction(
                if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            )
        } finally {
            root.recycle()
        }
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable) return node

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findScrollable(child)
            if (found != null) return found
            child.recycle()
        }
        return null
    }

    private fun performTap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        duration: Long
    ) {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0,
                    duration.coerceIn(100, 2000)
                )
            )
            .build()
        dispatchGesture(gesture, null, null)
    }
}
