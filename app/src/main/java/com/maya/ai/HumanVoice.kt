package com.maya.ai

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.io.File

object HumanVoice {
    @Volatile var lastEngine: String = "tts"
    @Volatile var playing: Boolean = false
    @Volatile var lastEnd: Long = 0L
    @Volatile var isRinging: Boolean = false

    private var player: MediaPlayer? = null

    fun mode(context: Context? = null): String =
        context?.getSharedPreferences("maya_voice", Context.MODE_PRIVATE)
            ?.getString("mode", "natural") ?: "natural"

    fun voiceName(context: Context? = null): String =
        context?.getSharedPreferences("maya_voice", Context.MODE_PRIVATE)
            ?.getString("voice_name", "") ?: ""

    fun systemVoices(tts: TextToSpeech? = null): List<Voice> =
        try { tts?.voices?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }

    fun speak(context: Context, text: String, assetName: String? = null): Int {
        if (text.isBlank() && assetName.isNullOrBlank()) return 0
        val appCtx = context.applicationContext

        val files = buildList {
            if (!assetName.isNullOrBlank()) {
                add(File(appCtx.filesDir, "voice/$assetName"))
                add(File(appCtx.cacheDir, "voice/$assetName"))
            }
            add(File(appCtx.filesDir, "voice/reply.mp3"))
            add(File(appCtx.cacheDir, "voice/reply.mp3"))
        }
        val hit = files.firstOrNull { it.exists() && it.length() > 0L }
        if (hit != null && playFile(hit)) return 1

        val assets = buildList {
            if (!assetName.isNullOrBlank()) add("voice/$assetName")
            add("voice/reply.mp3")
        }
        for (path in assets) {
            if (playAsset(appCtx, path)) return 1
        }
        return 0
    }

    fun playFile(file: File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        stop()
        return runCatching {
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { stop() }
                setOnErrorListener { _, _, _ -> stop(); true }
                prepare()
                start()
            }
            playing = true
            lastEngine = "human-audio"
            true
        }.getOrDefault(false)
    }

    fun playAsset(context: Context, assetPath: String): Boolean {
        stop()
        return runCatching {
            val afd = context.assets.openFd(assetPath)
            player = MediaPlayer().apply {
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                setOnCompletionListener { stop() }
                setOnErrorListener { _, _, _ -> stop(); true }
                prepare()
                start()
            }
            playing = true
            lastEngine = "human-audio"
            true
        }.getOrDefault(false)
    }

    fun stop() {
        player?.runCatching {
            if (isPlaying) stop()
            reset()
            release()
        }
        player = null
        playing = false
        lastEnd = System.currentTimeMillis()
    }

    fun shutdown() {
        stop()
        isRinging = false
    }

    @Volatile
    private var onlinePlayer: android.media.MediaPlayer? = null

fun speakOnlineFirst(
        context: Context,
        text: String,
        onlineUrlTemplate: String? = null,
        onFallbackTts: (() -> Unit)? = null
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences("maya_voice_prefs", Context.MODE_PRIVATE)
        val tpl = (onlineUrlTemplate ?: prefs.getString("online_tts_url", "")).orEmpty().trim()
        if (tpl.isBlank()) {
            onFallbackTts?.invoke()
            return
        }

        val fallbackDone = AtomicBoolean(false)
        fun triggerFallback() {
            if (fallbackDone.compareAndSet(false, true)) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    onFallbackTts?.invoke()
                }
            }
        }

        val timeoutHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val timeoutRunnable = Runnable {
            try {
                onlinePlayer?.reset()
            } catch (_: Exception) {}
            triggerFallback()
        }
        timeoutHandler.postDelayed(timeoutRunnable, 1800L)

        Thread {
            try {
                val encoded = java.net.URLEncoder.encode(clean, "UTF-8")
                val url = if (tpl.contains("{text}")) tpl.replace("{text}", encoded) else "$tpl$encoded"
                synchronized(this) {
                    try { onlinePlayer?.release() } catch (_: Exception) {}
                    onlinePlayer = android.media.MediaPlayer().apply {
                        setAudioAttributes(
                            android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        setDataSource(url)
                        setOnPreparedListener { mp ->
                            timeoutHandler.removeCallbacks(timeoutRunnable)
                            if (!fallbackDone.get()) {
                                mp.start()
                            } else {
                                try { mp.release() } catch (_: Exception) {}
                            }
                        }
                        setOnCompletionListener { mp ->
                            timeoutHandler.removeCallbacks(timeoutRunnable)
                            try { mp.release() } catch (_: Exception) {}
                            if (onlinePlayer === mp) onlinePlayer = null
                        }
                        setOnErrorListener { mp, _, _ ->
                            timeoutHandler.removeCallbacks(timeoutRunnable)
                            try { mp.release() } catch (_: Exception) {}
                            if (onlinePlayer === mp) onlinePlayer = null
                            triggerFallback()
                            true
                        }
                        prepareAsync()
                    }
                }
            } catch (_: Exception) {
                timeoutHandler.removeCallbacks(timeoutRunnable)
                triggerFallback()
            }
        }.start()
    }
}

fun mayaNormalizeVoice(
    tts: TextToSpeech?,
    rate: Float = 0.94f,
    pitch: Float = 0.96f
) {
    val t = tts ?: return
    try {
        val voices = t.voices
        if (!voices.isNullOrEmpty()) {
            val chosen = voices
                .filter { v ->
                    val name = v.name.lowercase()
                    val lang = v.locale?.language.orEmpty()
                    val tag = v.locale?.toLanguageTag().orEmpty()
                    !name.contains("espeak") && (
                        lang.equals("hi", true) ||
                        tag.startsWith("hi-IN", true) ||
                        tag.startsWith("en-IN", true)
                    )
                }
                .maxByOrNull { v ->
                    val name = v.name.lowercase()
                    val tag = v.locale?.toLanguageTag().orEmpty()
                    var score = 0
                    if (v.locale?.language.equals("hi", true)) score += 60
                    if (tag.startsWith("hi-IN", true)) score += 25
                    if (tag.startsWith("en-IN", true)) score += 10
                    if (name.contains("neural") || name.contains("wavenet") || name.contains("network")) score += 50
                    if (name.contains("female") || name.contains("hie") || name.contains("hid") || name.contains("sfg") || name.contains("tdf")) score += 25
                    if (v.quality >= Voice.QUALITY_VERY_HIGH) score += 25
                    else if (v.quality >= Voice.QUALITY_HIGH) score += 15
                    score
                }
            if (chosen != null) {
                try { t.voice = chosen } catch (_: Exception) {}
            }
        }
        t.setSpeechRate(rate.coerceIn(0.88f, 1.02f))
        t.setPitch(pitch.coerceIn(0.90f, 1.05f))
    } catch (_: Exception) {}
}
