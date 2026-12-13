package com.maya.ai

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

class MayaService : Service() {
    companion object {
        const val PAUSE = "com.maya.ai.PAUSE"
        const val RESUME = "com.maya.ai.RESUME"
        private const val CHANNEL = "maya_voice"
        private const val ID = 101
    }

    private var model: Model? = null
    private var speech: SpeechService? = null
    private var loading = false
    private val handler = Handler(Looper.getMainLooper())
    private val wd = Handler(Looper.getMainLooper())
    private val watchdog = object : Runnable {
        override fun run() {
            if (active && speech == null && !loading) startRecognition()
            wd.postDelayed(this, 8000)
        }
    }
    private var lastDbg = 0L
    private var dbg = "start"
    private var callHelper: CallHelper? = null
    private var callOnly = false
    private var active = false

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL, "Maya Voice Status",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Maya microphone status"
            setSound(null, null)
            enableVibration(false)
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
        startForeground(ID, notification(false))
        wd.postDelayed(watchdog, 8000)
        callHelper = CallHelper(this)
        callHelper?.register()
    }

    private fun notification(online: Boolean): Notification {
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (online) "MAYA • ONLINE" else "MAYA • OFFLINE")
            .setContentText(
                if (online) "Microphone active · " + dbg
                else "Background listening is paused"
            )
            .setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateStatus(online: Boolean) {
        getSystemService(NotificationManager::class.java)
            .notify(ID, notification(online))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        when (intent?.action) {
            PAUSE -> {
                active = false
                handler.removeCallbacksAndMessages(null)
                stopRecognition()
                updateStatus(false)
            }
            RESUME, null -> {
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                    active = true
                    updateStatus(true)
                    startRecognition()
                } else {
                    active = false
                    updateStatus(false)
                }
            }
        }
        return START_STICKY
    }

    private fun stopRecognition() {
        try {
            speech?.stop()
            speech?.shutdown()
        } catch (_: Exception) {}
        speech = null
    }

    private fun startRecognition() {
        if (!active) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) return
        if (speech != null) return
        val m = model
        if (m == null) {
            if (loading) return
            loading = true
            StorageService.unpack(this, "model-hi", "model",
                { loaded ->
                    model = loaded
                    dbg = "model ready"
                    loading = false
                    handler.post { startRecognition() }
                },
                { e ->
                    dbg = "model ERROR: " + e.message
                    loading = false
                })
            return
        }
        try {
            val rec = Recognizer(m, 16000.0f)
            speech = SpeechService(rec, 16000.0f)
            speech?.startListening(listener)
        } catch (_: Exception) {
            speech = null
            restartLater()
        }
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) {
            check(hypothesis, "partial")
            val now = System.currentTimeMillis()
            if (hypothesis != null && now - lastDbg > 1000) {
                lastDbg = now
                val p = try { JSONObject(hypothesis).optString("partial", "") } catch (_: Exception) { "" }
                if (p.isNotEmpty()) { dbg = "sun raha: " + p.take(25); updateStatus(active) }
            }
        }
        override fun onResult(hypothesis: String?) { check(hypothesis, "text") }
        override fun onFinalResult(hypothesis: String?) {}
        override fun onError(exception: Exception?) { dbg = "err: " + exception?.message; updateStatus(active); restartLater() }
        override fun onTimeout() { restartLater() }
    }

    private fun check(hypothesis: String?, key: String) {
        if (hypothesis == null) return
        val rawText = try { JSONObject(hypothesis).optString(key, "").lowercase() } catch (_: Exception) { "" }
        if (callHelper?.onSpoken(rawText, key) == true) return
        if (key == "text" && rawText.isNotEmpty()) { dbg = "suna: " + rawText.take(25); updateStatus(active) }
        if (!active || callOnly) return
        val spoken = try {
            JSONObject(hypothesis).optString(key, "").lowercase()
        } catch (_: Exception) { "" }
        val words = spoken.trim().split(" ").filter { it.isNotEmpty() }
        val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val limit = if (am.isMusicActive) 2 else 6
        if (key == "partial" && am.isMusicActive) return
        if (words.size <= limit && words.any { w -> listOf("maya", "maia", "maiya", "माय", "मया", "मैया").any { w.contains(it) } }) {
            active = false
            handler.removeCallbacksAndMessages(null)
            stopRecognition()
            updateStatus(false)
            val open = Intent(this, MainActivity::class.java).apply {
                putExtra("wake_text", spoken)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(open)
        }
    }

    private fun restartLater() {
        if (active) {
            stopRecognition()
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({ startRecognition() }, 2000)
        }
    }

    override fun onDestroy() {
        wd.removeCallbacksAndMessages(null)
        active = false
        handler.removeCallbacksAndMessages(null)
        stopRecognition()
        callHelper?.shutdown()
        try { model?.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    fun beginCallListen() {
        handler.post {
            if (!active) {
                callOnly = true
                active = true
                startRecognition()
            }
        }
    }

    fun endCallListen() {
        handler.post {
            if (callOnly) {
                callOnly = false
                active = false
                stopRecognition()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
