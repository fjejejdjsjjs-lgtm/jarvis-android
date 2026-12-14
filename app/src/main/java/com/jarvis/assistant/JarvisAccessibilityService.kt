package com.jarvis.assistant

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Mantenemos referencia activa para lectura y control bajo demanda
    }

    override fun onInterrupt() {
        // Sin acciones pendientes
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun navigate(direction: String): Boolean {
        return when (direction.uppercase()) {
            "INICIO", "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "ATRAS", "ATRÁS", "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "RECIENTES", "APPS" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "NOTIFICACIONES" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            else -> false
        }
    }

    fun clickByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(targetText) ?: return false
        for (node in matches) {
            if (clickNodeOrParent(node)) return true
        }
        return false
    }

    fun clickWhatsAppSendDelayed(delayMs: Long = 1600L) {
        mainHandler.postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            // Intentar por ID oficial del botón enviar de WhatsApp
            val byId = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send")
            if (!byId.isNullOrEmpty()) {
                for (node in byId) {
                    if (clickNodeOrParent(node)) return@postDelayed
                }
            }
            // Respaldo por descripción/texto en español o inglés
            val labels = listOf("Enviar", "Send")
            for (label in labels) {
                val byDesc = findNodeByContentDescription(root, label)
                if (byDesc != null && clickNodeOrParent(byDesc)) return@postDelayed
            }
        }, delayMs)
    }

    fun readScreenSummary(maxChars: Int = 500): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        collectText(root, sb, maxChars)
        return sb.toString().trim()
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder, maxChars: Int) {
        if (node == null || sb.length >= maxChars) return
        val txt = node.text?.toString()?.trim()
        if (!txt.isNullOrEmpty()) {
            if (sb.isNotEmpty()) sb.append(" | ")
            sb.append(txt)
        }
        for (i in 0 until node.childCount) {
            if (sb.length >= maxChars) break
            collectText(node.getChild(i), sb, maxChars)
        }
    }

    private fun findNodeByContentDescription(
        node: AccessibilityNodeInfo?,
        target: String
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        val desc = node.contentDescription?.toString()
        if (desc != null && desc.equals(target, ignoreCase = true)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findNodeByContentDescription(node.getChild(i), target)
            if (found != null) return found
        }
        return null
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo?): Boolean {
        var current = node
        var depth = 0
        while (current != null && depth < 5) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            depth++
        }
        return false
    }
}
