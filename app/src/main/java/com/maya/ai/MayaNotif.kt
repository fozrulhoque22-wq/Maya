package com.maya.ai

import android.app.Notification
import android.content.Context
import android.media.AudioManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MayaNotif : NotificationListenerService() {
    companion object {
        @Volatile var instance: MayaNotif? = null
        private val lastSeen = HashMap<String, String>()
        private val pool = Executors.newSingleThreadExecutor()
        private val queued = AtomicInteger(0)
    }

    private var tts: TextToSpeech? = null
    @Volatile private var ready = false

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        if (tts == null) {
            tts = TextToSpeech(applicationContext) { s -> ready = (s == TextToSpeech.SUCCESS) }
        }
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        try { tts?.shutdown() } catch (_: Exception) {}
        tts = null
        ready = false
        super.onDestroy()
    }

    fun stopTts() {
        try { tts?.stop() } catch (_: Exception) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            read(sbn)
        } catch (_: Exception) {}
    }

    private fun read(sbn: StatusBarNotification) {
        if (!getSharedPreferences("m", 0).getBoolean("nread", true)) return
        val pkg = sbn.packageName
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
        if (sbn.isOngoing) return
        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return
        val cat = n.category
        if (cat == Notification.CATEGORY_TRANSPORT || cat == Notification.CATEGORY_PROGRESS ||
            cat == Notification.CATEGORY_SERVICE || cat == Notification.CATEGORY_CALL ||
            cat == Notification.CATEGORY_ALARM || cat == Notification.CATEGORY_SYSTEM) return
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        var text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))
            ?.toString()?.trim() ?: ""
        if (title.isEmpty() && text.isEmpty()) return

        val sig = title + "|" + text
        synchronized(lastSeen) {
            if (lastSeen[sbn.key] == sig) return
            lastSeen[sbn.key] = sig
            if (lastSeen.size > 300) lastSeen.clear()
        }

        val otpWords = Regex("(?i)(otp|one.?time|verification|verify|code|कोड|ओटीपी|पिन)")
        if (otpWords.containsMatchIn(title + " " + text) && Regex("\\d{4,8}").containsMatchIn(text)) {
            text = "ओटीपी आया है"
        }
        if (text.length > 180) text = text.substring(0, 180)
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
        val msg = if (title.isNotEmpty() && text.isNotEmpty()) {
            app + " से: " + title + "। " + text
        } else {
            app + " से: " + title + text
        }

        if (queued.get() >= 4) return
        queued.incrementAndGet()
        pool.execute {
            try {
                var w = 0
                while ((HumanVoice.playing || System.currentTimeMillis() < HumanVoice.lastEnd + 600) && w < 100) {
                    Thread.sleep(100)
                    w++
                }
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_RINGTONE ||
                    am.mode == AudioManager.MODE_IN_COMMUNICATION) return@execute
                say(msg)
            } catch (_: Exception) {
            } finally {
                queued.decrementAndGet()
            }
        }
    }

    private fun say(text: String) {
        val t = tts ?: return
        if (!ready) return
        try {
            t.language = Locale("hi", "IN")
            val want = getSharedPreferences("m", 0).getString("sv", "") ?: ""
            val vs = (t.voices ?: emptySet<Voice>())
                .filter { it.locale.language == "hi" }
                .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired })
            val pick = vs.firstOrNull { it.name == want } ?: vs.firstOrNull()
            if (pick != null) t.voice = pick
        } catch (_: Exception) {}
        val latch = CountDownLatch(1)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { latch.countDown() }
            override fun onError(id: String?) { latch.countDown() }
        })
        HumanVoice.playing = true
        try {
            if (t.also { mayaNormalizeVoice(it) }.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nt" + System.nanoTime()) == TextToSpeech.ERROR) return
            latch.await(45, TimeUnit.SECONDS)
        } finally {
            HumanVoice.playing = false
            HumanVoice.lastEnd = System.currentTimeMillis()
        }
    }
}
