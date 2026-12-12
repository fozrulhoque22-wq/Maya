package com.maya.ai

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import android.speech.*
import java.util.Locale

class MayaService : Service() {

    companion object {
        const val PAUSE = "com.maya.ai.PAUSE"
        const val RESUME = "com.maya.ai.RESUME"
    }

    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var active = false

    override fun onCreate() {
        super.onCreate()

        val channel = NotificationChannel(
            "maya_voice",
            "Maya Voice Listening",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)

        val notification = Notification.Builder(this, "maya_voice")
            .setContentTitle("Maya is listening")
            .setContentText("Background microphone listening is active")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        startForeground(101, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        when (intent?.action) {
            PAUSE -> {
                active = false
                handler.removeCallbacksAndMessages(null)
                stopRecognition()
            }
            RESUME, null -> {
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                    active = true
                    startRecognition()
                }
            }
        }
        return START_STICKY
    }

    private fun stopRecognition() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {}
        recognizer = null
    }

    private fun startRecognition() {
        if (!active) return

        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) return

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            restart()
            return
        }

        stopRecognition()

        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)

            recognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val words = results?.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION
                    )
                    val spoken = words?.firstOrNull()?.lowercase(Locale.ROOT) ?: ""

                    if (spoken.contains("maya") || spoken.contains("माया")) {
                        active = false
                        stopRecognition()

                        val open = Intent(this@MayaService, MainActivity::class.java)
                        open.putExtra("wake_text", spoken)
                        open.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                        )
                        startActivity(open)
                    } else {
                        restart()
                    }
                }

                override fun onError(error: Int) { restart() }
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(results: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            }
            recognizer?.startListening(request)
        } catch (_: Exception) {
            restart()
        }
    }

    private fun restart() {
        if (active) {
            handler.removeCallbacksAndMessages(null)
            handler.postDelayed({ startRecognition() }, 1200)
        }
    }

    override fun onDestroy() {
        active = false
        handler.removeCallbacksAndMessages(null)
        stopRecognition()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
