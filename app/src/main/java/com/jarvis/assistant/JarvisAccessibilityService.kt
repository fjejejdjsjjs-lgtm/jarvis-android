package com.jarvis.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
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
    }

    override fun onInterrupt() {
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
            "AJUSTES_RAPIDOS", "QUICK" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            else -> false
        }
    }

    fun performSwipe(direction: String): Boolean {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        val path = Path()
        when (direction.uppercase()) {
            "ARRIBA", "UP", "BAJAR" -> {
                path.moveTo(cx, dm.heightPixels * 0.78f)
                path.lineTo(cx, dm.heightPixels * 0.22f)
            }
            "ABAJO", "DOWN", "SUBIR" -> {
                path.moveTo(cx, dm.heightPixels * 0.25f)
                path.lineTo(cx, dm.heightPixels * 0.78f)
            }
            "IZQUIERDA", "LEFT" -> {
                path.moveTo(dm.widthPixels * 0.85f, cy)
                path.lineTo(dm.widthPixels * 0.15f, cy)
            }
            "DERECHA", "RIGHT" -> {
                path.moveTo(dm.widthPixels * 0.15f, cy)
                path.lineTo(dm.widthPixels * 0.85f, cy)
            }
            else -> return false
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 320L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun clickByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(targetText)
        if (!matches.isNullOrEmpty()) {
            for (node in matches) {
                if (clickNodeOrParent(node)) return true
            }
        }
        val byDesc = findNodeByContentDescription(root, targetText)
        if (byDesc != null && clickNodeOrParent(byDesc)) return true
        return false
    }

    fun typeTextInActiveOrFirstField(text: String, submitAfter: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val target = if (focused != null && focused.isEditable) focused else findFirstEditableNode(root)
        if (target == null) return false

        setNodeText(target, text)
        if (submitAfter) {
            mainHandler.postDelayed({
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
                clickSendButtonNow()
            }, 350L)
        }
        return true
    }

    fun clickSendButtonNow(): Boolean {
        val root = rootInActiveWindow ?: return false

        val sendIds = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send",
            "org.telegram.messenger:id/chat_send_button",
            "com.google.android.apps.messaging:id/send_message_button_icon"
        )
        for (id in sendIds) {
            val found = root.findAccessibilityNodeInfosByViewId(id)
            if (!found.isNullOrEmpty()) {
                for (node in found) {
                    if (clickNodeOrParent(node)) return true
                }
            }
        }

        val labels = listOf("Enviar", "Send", "Publicar", "Mandar")
        for (label in labels) {
            val byDesc = findNodeByContentDescription(root, label)
            if (byDesc != null && clickNodeOrParent(byDesc)) return true
            val byText = root.findAccessibilityNodeInfosByText(label)
            if (!byText.isNullOrEmpty()) {
                for (node in byText) {
                    if (clickNodeOrParent(node)) return true
                }
            }
        }
        return false
    }

    fun clickCameraShutterDelayed(delayMs: Long = 2000L) {
        mainHandler.postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            val hints = listOf("Tomar foto", "Disparador", "Shutter", "Capturar", "Capture", "Hacer foto", "Foto")
            for (h in hints) {
                val byDesc = findNodeByContentDescription(root, h)
                if (byDesc != null && clickNodeOrParent(byDesc)) return@postDelayed
            }
        }, delayMs)
    }

    fun searchAndPlayInApp(query: String, autoPlay: Boolean = true, delayMs: Long = 1500L) {
        mainHandler.postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed

            val searchHints = listOf(
                "Buscar",
                "Search",
                "Buscar en Spotify",
                "Buscar en YouTube",
                "Qué quieres escuchar",
                "Buscar programas"
            )
            var editable = findFirstEditableNode(root)
            if (editable == null) {
                for (hint in searchHints) {
                    val node = findNodeByContentDescription(root, hint)
                        ?: root.findAccessibilityNodeInfosByText(hint)?.firstOrNull()
                    if (node != null && clickNodeOrParent(node)) {
                        break
                    }
                }
            }

            mainHandler.postDelayed({
                val freshRoot = rootInActiveWindow ?: return@postDelayed
                val editNode = freshRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?.takeIf { it.isEditable }
                    ?: findFirstEditableNode(freshRoot)
                if (editNode != null) {
                    setNodeText(editNode, query)
                    mainHandler.postDelayed({
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            editNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                        }
                        if (autoPlay) {
                            mainHandler.postDelayed({
                                tryAutoPlayFirstResult(query)
                            }, 1600L)
                        }
                    }, 400L)
                }
            }, 850L)
        }, delayMs)
    }

    private fun tryAutoPlayFirstResult(query: String) {
        val root = rootInActiveWindow ?: return
        val playHints = listOf("Reproducir", "Play", "Ver ahora", "Reproducir ahora")
        for (hint in playHints) {
            val node = findNodeByContentDescription(root, hint)
                ?: root.findAccessibilityNodeInfosByText(hint)?.firstOrNull()
            if (node != null && clickNodeOrParent(node)) return
        }
        // Fallback: tocar la primera coincidencia del título buscado que no sea el campo de texto
        val firstWord = query.trim().split(" ").firstOrNull().orEmpty()
        if (firstWord.length >= 3) {
            val matches = root.findAccessibilityNodeInfosByText(firstWord)
            if (!matches.isNullOrEmpty()) {
                for (node in matches) {
                    if (!node.isEditable && clickNodeOrParent(node)) return
                }
            }
        }
    }

    private fun setNodeText(node: AccessibilityNodeInfo, text: String) {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findFirstEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditableNode(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    fun readScreenSummary(maxChars: Int = 850): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg.isNotBlank()) {
            sb.append("[App activa: ").append(pkg).append("] ")
        }
        collectText(root, sb, maxChars)
        return sb.toString().trim()
    }

    private fun collectText(node: AccessibilityNodeInfo?, sb: StringBuilder, maxChars: Int) {
        if (node == null || sb.length >= maxChars) return
        val txt = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = when {
            txt.isNotEmpty() -> txt
            desc.isNotEmpty() -> desc
            else -> ""
        }
        if (label.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append(" | ")
            val prefix = when {
                node.isEditable -> "CAMPO:"
                node.isClickable -> "BTN:"
                else -> ""
            }
            sb.append(prefix).append(label.take(60))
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
        if (desc != null && desc.contains(target, ignoreCase = true)) {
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
        while (current != null && depth < 6) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            depth++
        }
        return false
    }
}
