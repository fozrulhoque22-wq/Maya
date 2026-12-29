package com.maya.ai

import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.widget.Toast
import java.util.Locale

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class UiItem(val label: String, val clickable: Boolean, val cx: Int, val cy: Int, val node: AccessibilityNodeInfo)

class MayaAccess : AccessibilityService() {
    private var mayaTts: TextToSpeech? = null
    private var mayaTtsReady = false

        private val uninstallPackages = setOf(
        "com.android.settings",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.miui.securitycenter",
        "com.coloros.appmanager"
    )

private val guardedBrowsers = setOf(
        "com.android.chrome",
        "com.brave.browser",
        "com.opera.browser",
        "com.opera.mini.native",
        "org.mozilla.firefox",
        "com.duckduckgo.mobile.android"
    )

    private val blockedKeywords = listOf(
        "sex", "xxx", "porn", "nsfw", "xvideos", "xnxx", "xhamster",
        "pornhub", "redtube", "youporn", "nude", "nudes", "cam", "webcam",
        "chudai", "chod", "lund", "gaand", "bhosd", "sexy", "adult", "18+"
    )

    private fun speakGuardWarning(msg: String) {
        try {
            if (mayaTts == null) {
                mayaTts = TextToSpeech(applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        mayaTtsReady = true
                        mayaTts?.language = Locale("hi", "IN")
                        mayaTts?.setSpeechRate(0.94f)
                        mayaTts?.setPitch(0.96f)
                        mayaTts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "maya_guard_tts")
                    }
                }
            } else if (mayaTtsReady) {
                mayaTts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "maya_guard_tts")
            }
        } catch (_: Exception) {}
    }

        private fun isUninstallScreen(pkg: String, text: String): Boolean {
        val isInstaller = pkg.contains("packageinstaller") ||
            pkg.contains("permissioncontroller") ||
            pkg.contains("securitycenter") ||
            pkg.contains("appmanager")
        if (isInstaller && (text.contains("maya") || text.contains("uninstall"))) {
            return true
        }
        if (pkg !in uninstallPackages) return false
        val hasMaya = text.contains("maya")
        val hasBlockAction = text.contains("uninstall") ||
            text.contains("an-instal") ||
            text.contains("remove app") ||
            text.contains("force stop") ||
            text.contains("clear data") ||
            text.contains("clear storage") ||
            text.contains("device admin") ||
            text.contains("deactivate")
        return hasMaya && hasBlockAction
    }

    private fun triggerMayaGuard() {
        val now = SystemClock.elapsedRealtime()
        val prefs = getSharedPreferences("maya_guard", MODE_PRIVATE)
        val last = prefs.getLong("maya_chrome_guard_last", 0L)
        if (now - last <= 5000L) return
        prefs.edit().putLong("maya_chrome_guard_last", now).apply()

        performGlobalAction(GLOBAL_ACTION_HOME)
        speakGuardWarning("Ye allowed nahi hai")
        Toast.makeText(applicationContext, "Maya: Browser se bahar", Toast.LENGTH_SHORT).show()

        try {
            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(intent)
        } catch (_: Exception) {}
    }

    companion object {
        @Volatile var latestScreenBase64: String? = null
        @Volatile var instance: MayaAccess? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg in guardedBrowsers) {
            val text = buildString {
                append(event?.text?.joinToString(" ").orEmpty())
                append(" ")
                append(event?.contentDescription?.toString().orEmpty())
                val srcNode = event?.source
                if (srcNode != null) {
                    append(" ")
                    append(srcNode.text?.toString().orEmpty())
                    append(" ")
                    append(srcNode.contentDescription?.toString().orEmpty())
                }
                val root = rootInActiveWindow
                if (root != null) {
                    append(" ")
                    append(root.text?.toString().orEmpty())
                    append(" ")
                    append(root.contentDescription?.toString().orEmpty())
                }
            }.lowercase()
            if (blockedKeywords.any { text.contains(it) }) {
                triggerMayaGuard()
            }
        }
        }
}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    fun screenSize(): Pair<Int, Int> {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
            return Pair(b.width(), b.height())
        }
        val d = resources.displayMetrics
        return Pair(d.widthPixels, d.heightPixels)
    }

    fun tap(x: Float, y: Float): Boolean {
        val p = Path()
        p.moveTo(x, y)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 80))
            .build()
        return dispatchGesture(g, null, null)
    }

    fun scroll(dir: String): Boolean {
        val size = screenSize()
        val w = size.first.toFloat()
        val h = size.second.toFloat()
        val p = Path()
        if (dir == "up") {
            p.moveTo(w / 2f, h * 0.3f)
            p.lineTo(w / 2f, h * 0.7f)
        } else {
            p.moveTo(w / 2f, h * 0.7f)
            p.lineTo(w / 2f, h * 0.3f)
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 350))
            .build()
        return dispatchGesture(g, null, null)
    }

    fun typeText(text: String): Boolean {
        val n = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    
        val pkg = rootInActiveWindow?.packageName?.toString() ?: ""
        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                clickWhatsAppSend()
            }, 400)
        }
}

    fun imeEnter(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 30) return false
        val n = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    @Volatile var lastItems: List<UiItem> = emptyList()

    private fun hasClickableParent(n: AccessibilityNodeInfo): Boolean {
        var p = n.parent
        var d = 0
        while (p != null && d < 6) {
            if (p.isClickable) return true
            p = p.parent
            d++
        }
        return false
    }

    fun scanUi(): String {
        val root = rootInActiveWindow ?: return ""
        val out = ArrayList<UiItem>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || out.size >= 60 || depth > 30) return
            val label = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
            if (n.isVisibleToUser && label.isNotEmpty()) {
                val r = android.graphics.Rect()
                n.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0) {
                    out.add(UiItem(label.take(60), n.isClickable || hasClickableParent(n), r.centerX(), r.centerY(), n))
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        lastItems = out
        val sb = StringBuilder()
        for (i in out.indices) {
            sb.append("[").append(i).append("] ").append(out[i].label)
            if (out[i].clickable) sb.append(" (clickable)")
            sb.append("\n")
        }
        return sb.toString()
    }

    fun clickItem(id: Int): Boolean {
        val u = lastItems.getOrNull(id) ?: return false
        var n: AccessibilityNodeInfo? = u.node
        var d = 0
        while (n != null && d < 6) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent
            d++
        }
        return tap(u.cx.toFloat(), u.cy.toFloat())
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun home(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun shotBase64(): String? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        var out: String? = null
        val latch = CountDownLatch(1)
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                try {
                    val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                    if (hw != null) {
                        val soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                        val w = 720
                        val h = soft.height * w / soft.width
                        val small = Bitmap.createScaledBitmap(soft, w, h, true)
                        val bo = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 70, bo)
                        out = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
                    }
                    r.hardwareBuffer.close()
                } catch (_: Exception) {}
                latch.countDown()
            }

            override fun onFailure(errorCode: Int) {
                latch.countDown()
            }
        })
        latch.await(5, TimeUnit.SECONDS)
        return out
    }

    fun clickWhatsAppSend(): Boolean {
        val root = rootInActiveWindow ?: return false
        val ids = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send"
        )
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            for (n in nodes) {
                if (n.isEnabled && (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK))) {
                    return true
                }
                var cur: AccessibilityNodeInfo? = n.parent
                var hops = 0
                while (cur != null && hops < 4) {
                    if (cur.isEnabled && cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true
                    }
                    cur = cur.parent
                    hops++
                }
            }
        }
        val labels = listOf("send", "bhejen", "भेजें", "सेंड")
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val desc = (n.contentDescription?.toString() ?: "").lowercase()
            val txt = (n.text?.toString() ?: "").lowercase()
            if (n.isEnabled && labels.any { desc == it || desc.contains(it) || txt == it }) {
                if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                var cur: AccessibilityNodeInfo? = n.parent
                var hops = 0
                while (cur != null && hops < 4) {
                    if (cur.isEnabled && cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                    cur = cur.parent
                    hops++
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    
    fun setText(text: String): Boolean {
        val n = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = android.os.Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }


    fun pressEnter(): Boolean {
        val n = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        return n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

fun typeAndSendWhatsApp(text: String, onDone: ((Boolean) -> Unit)? = null) {
        if (!setText(text)) {
            onDone?.invoke(false)
            return
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val sent = clickWhatsAppSend()
            if (sent) {
                onDone?.invoke(true)
            } else {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    val retry = clickWhatsAppSend() || pressEnter()
                    onDone?.invoke(retry)
                }, 450)
            }
        }, 350)
    }


    fun isNetworkAvailable(): Boolean {
        return try {
            val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }

    fun getScreenContextOfflineFirst(onResult: (mode: String, payload: String) -> Unit) {
        val uiText = try { scanUi() } catch (_: Exception) { "" }
        if (!isNetworkAvailable()) {
            onResult("offline", if (uiText.isBlank()) "ऑफलाइन मोड: स्क्रीन पर कुछ नहीं मिला।" else uiText)
            return
        }
        refreshScreenCache(2500L) { b64 ->
            if (!b64.isNullOrBlank()) {
                onResult("online", b64)
            } else {
                onResult("offline", if (uiText.isBlank()) "स्क्रीन कैश खाली है, ऑफलाइन UI मोड चालू।" else uiText)
            }
        }
    }

    fun refreshScreenCache(minGapMs: Long = 2500L, onReady: ((String?) -> Unit)? = null) {
        onReady?.invoke(latestScreenBase64)
    }

    fun returnToPreviousApp() {
        try {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } catch (_: Exception) {}
    }
}
