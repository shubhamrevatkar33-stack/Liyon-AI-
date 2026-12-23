package com.shubhamrevatkar.liyon

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Automates:
 * 1) WhatsApp auto-tap on Send button
 * 2) YouTube auto-tap on first REAL song/video result (skips ads & channels!)
 */
class LiyonAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var pendingWhatsAppSendAt: Long = 0L

        @Volatile
        var pendingYouTubePlayAt: Long = 0L

        fun requestWhatsAppSend() {
            pendingWhatsAppSendAt = System.currentTimeMillis()
        }

        fun requestYouTubeAutoPlay() {
            pendingYouTubePlayAt = System.currentTimeMillis()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastActionTs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        val now = System.currentTimeMillis()
        if (now - lastActionTs < 900L) return

        val root = rootInActiveWindow ?: return

        // 1. WhatsApp auto-send
        if ((pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") &&
            pendingWhatsAppSendAt > 0L && now - pendingWhatsAppSendAt < 18_000L
        ) {
            val sendBtn = findSendButton(root)
            if (sendBtn != null && sendBtn.isEnabled) {
                sendBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                pendingWhatsAppSendAt = 0L
                lastActionTs = now
                handler.postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK) }, 650L)
            }
            return
        }

        // 2. YouTube auto-play (skip top ad / channel!)
        if (pkg == "com.google.android.youtube" &&
            pendingYouTubePlayAt > 0L && now - pendingYouTubePlayAt < 15_000L
        ) {
            val videoNode = findFirstRealYouTubeVideo(root)
            if (videoNode != null) {
                val clicked = clickNodeOrParent(videoNode)
                if (!clicked) {
                    val r = android.graphics.Rect()
                    videoNode.getBoundsInScreen(r)
                    if (!r.isEmpty) {
                        tapAt(r.exactCenterX(), r.exactCenterY())
                    }
                }
                pendingYouTubePlayAt = 0L
                lastActionTs = now
            }
        }
    }

    private fun findSendButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val ids = listOf("com.whatsapp:id/send", "com.whatsapp.w4b:id/send")
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            if (!nodes.isNullOrEmpty()) return nodes.first()
        }
        return findByDesc(root, listOf("send", "भेजें"))
    }

    private fun findByDesc(node: AccessibilityNodeInfo?, keys: List<String>): AccessibilityNodeInfo? {
        if (node == null) return null
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        if (desc.isNotEmpty() && keys.any { desc == it || desc.contains(it) } && node.isClickable) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findByDesc(node.getChild(i), keys)
            if (found != null) return found
        }
        return null
    }

    private fun findFirstRealYouTubeVideo(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        val isAd = desc.contains("sponsored") || desc.contains("ad ·") || desc.startsWith("ad ")
        val isChannelOnly = desc.contains("subscribe") && !desc.contains("views")
        val looksLikeVideo = (desc.contains("views") || desc.contains("play video") ||
            desc.contains("minute") || desc.contains("second") || desc.contains("ago")) &&
            desc.length > 25 && !isAd && !isChannelOnly

        if (looksLikeVideo) return node
        for (i in 0 until node.childCount) {
            val found = findFirstRealYouTubeVideo(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        repeat(4) {
            if (cur == null) return false
            if (cur!!.isClickable) {
                return cur!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur!!.parent
        }
        return false
    }

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }
}
