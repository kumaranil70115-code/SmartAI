package com.smartai.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class SmartAIAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SmartAIAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null

        private val APP_ALIASES = mapOf(
            "व्हाट्सएप" to "whatsapp",
            "व्हाट्सऐप" to "whatsapp",
            "वाट्सएप" to "whatsapp",
            "what's up" to "whatsapp",
            "whats app" to "whatsapp",
            "यूट्यूब" to "youtube",
            "यू ट्यूब" to "youtube",
            "you tube" to "youtube",
            "इंस्टाग्राम" to "instagram",
            "इंस्टा" to "instagram",
            "insta" to "instagram",
            "क्रोम" to "chrome",
            "गूगल क्रोम" to "chrome",
            "गूगल" to "google",
            "कैमरा" to "camera",
            "सेटिंग्स" to "settings",
            "सेटिंग" to "settings",
            "गैलरी" to "gallery",
            "प्ले स्टोर" to "play store",
            "जीमेल" to "gmail",
            "फेसबुक" to "facebook",
            "fb" to "facebook",
            "टेलीग्राम" to "telegram",
            "फोन" to "phone",
            "डायलर" to "phone",
            "मैसेज" to "messages",
            "मैसेजेस" to "messages",
            "कैलकुलेटर" to "calculator",
            "मैप्स" to "maps",
            "गूगल मैप्स" to "maps",
            "स्पॉटिफाई" to "spotify"
        )

        /**
         * Launch any installed app by matching its app label or common Hindi/English alias.
         * Can be called from either AccessibilityService or VoiceAssistantService.
         */
        fun openAppByName(context: Context, appQuery: String): Boolean {
            var query = appQuery.trim().lowercase()
            if (query.isEmpty()) return false
            query = APP_ALIASES[query] ?: query
            val compactQuery = query.replace(" ", "")

            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)

            var exactMatchPkg: String? = null
            var prefixMatchPkg: String? = null
            var containsMatchPkg: String? = null
            var pkgMatchPkg: String? = null

            for (resolveInfo in apps) {
                val pkg = resolveInfo.activityInfo.packageName
                val label = resolveInfo.loadLabel(pm).toString().trim().lowercase()
                val compactLabel = label.replace(" ", "")

                if (label == query || compactLabel == compactQuery) {
                    exactMatchPkg = pkg
                    break
                }
                if (prefixMatchPkg == null && (label.startsWith(query) || compactLabel.startsWith(compactQuery))) {
                    prefixMatchPkg = pkg
                }
                if (containsMatchPkg == null && (label.contains(query) || compactLabel.contains(compactQuery))) {
                    containsMatchPkg = pkg
                }
                if (pkgMatchPkg == null && compactQuery.length >= 3 && pkg.lowercase().contains(compactQuery)) {
                    pkgMatchPkg = pkg
                }
            }

            val targetPkg = exactMatchPkg ?: prefixMatchPkg ?: containsMatchPkg ?: pkgMatchPkg ?: return false
            val launchIntent = pm.getLaunchIntentForPackage(targetPkg) ?: return false
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            return try {
                context.startActivity(launchIntent)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Keep service alive; screen tree is queried on-demand via rootInActiveWindow
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    fun openAppByName(appQuery: String): Boolean = openAppByName(this, appQuery)

    /**
     * Collect visible text and interactive elements on the current screen for AI context.
     */
    fun getScreenSummary(maxItems: Int = 35): String {
        val root = rootInActiveWindow ?: return "Screen unavailable"
        val items = mutableListOf<String>()

        fun traverse(node: AccessibilityNodeInfo?) {
            if (node == null || items.size >= maxItems) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val label = text.ifEmpty { desc }

            if (label.isNotEmpty() && (node.isClickable || node.isEditable || label.length <= 60)) {
                val tag = when {
                    node.isEditable -> "[INPUT]"
                    node.isClickable -> "[BTN]"
                    else -> "[TXT]"
                }
                items.add("$tag $label")
            }
            for (i in 0 until node.childCount) {
                traverse(node.getChild(i))
            }
        }

        traverse(root)
        return if (items.isEmpty()) "Empty screen" else items.joinToString("\n")
    }

    /**
     * Find a node matching text/contentDescription and click it (or its clickable ancestor).
     */
    fun clickByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val query = targetText.trim().lowercase()
        if (query.isEmpty()) return false

        fun findAndClick(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()

            if (text.contains(query) || desc.contains(query)) {
                var clickable: AccessibilityNodeInfo? = node
                while (clickable != null && !clickable.isClickable) {
                    clickable = clickable.parent
                }
                if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            for (i in 0 until node.childCount) {
                if (findAndClick(node.getChild(i))) return true
            }
            return false
        }

        return findAndClick(root)
    }

    /**
     * Type text into the currently focused or first editable input field on screen.
     */
    fun typeIntoFocusedOrFirstInput(textToType: String): Boolean {
        val root = rootInActiveWindow ?: return false

        fun findEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isEditable && node.isFocused) return node
            for (i in 0 until node.childCount) {
                val found = findEditable(node.getChild(i))
                if (found != null) return found
            }
            return null
        }

        fun findAnyEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isEditable) return node
            for (i in 0 until node.childCount) {
                val found = findAnyEditable(node.getChild(i))
                if (found != null) return found
            }
            return null
        }

        val target = findEditable(root) ?: findAnyEditable(root) ?: return false
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, textToType)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /**
     * Perform a smooth swipe gesture to scroll up or down.
     */
    fun scrollScreen(down: Boolean): Boolean {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val startY = if (down) metrics.heightPixels * 0.75f else metrics.heightPixels * 0.25f
        val endY = if (down) metrics.heightPixels * 0.25f else metrics.heightPixels * 0.75f

        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
}
