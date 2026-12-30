package com.maya.ai

import android.content.Context
import android.media.MediaPlayer
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

/**
 * MayaVoiceEngine (Human-like Hindi/Indian Voice)
 * - Selects the highest-quality natural female hi-IN / en-IN voice available on the device.
 * - Uses warm pitch (1.06f) and slightly relaxed pacing (0.93f) to avoid robotic delivery.
 * - Splits long sentences into natural breathing chunks.
 * - Supports optional custom neural TTS URL template for cloud MP3 voices.
 */
class MayaVoiceEngine(
    private val context: Context,
    private val onReady: (() -> Unit)? = null
) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    private var mediaPlayer: MediaPlayer? = null
    private val ioExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var isReady = false

    // Optional: set a neural TTS endpoint like "https://your-server/tts?text=%s"
    var customTtsUrlTemplate: String? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            configureNaturalVoice()
            isReady = true
            onReady?.invoke()
        }
    }

    private fun configureNaturalVoice() {
        val engine = tts ?: return
        val hiLocale = Locale("hi", "IN")
        val langRes = engine.setLanguage(hiLocale)
        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale("en", "IN"))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val voices = engine.voices ?: emptySet()
            val bestVoice = voices
                .filter { v ->
                    val lang = v.locale.language.lowercase(Locale.ROOT)
                    lang == "hi" || (lang == "en" && v.locale.country.equals("IN", ignoreCase = true))
                }
                .maxByOrNull { v -> scoreVoice(v) }

            if (bestVoice != null) {
                try {
                    engine.voice = bestVoice
                } catch (_: Exception) {
                }
            }
        }

        mayaNormalizeVoice(engine, 0.95f, 0.96f)
    }

    private fun scoreVoice(voice: Voice): Int {
        var score = 0
        val name = voice.name.lowercase(Locale.ROOT)
        if (voice.locale.language.equals("hi", ignoreCase = true)) score += 50
        if (voice.locale.country.equals("IN", ignoreCase = true)) score += 20
        if (name.contains("neural") || name.contains("wavenet") || name.contains("network")) score += 45
        if (name.contains("female") || name.contains("hie") || name.contains("hid") || name.contains("sfg") || name.contains("tdf")) score += 25
        if (!voice.isNetworkConnectionRequired) score += 10
        if (voice.quality >= Voice.QUALITY_HIGH) score += 15
        if (voice.quality >= Voice.QUALITY_VERY_HIGH) score += 25
        return score
    }

    fun speak(text: String, flush: Boolean = true) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        val template = customTtsUrlTemplate
        if (!template.isNullOrBlank()) {
            speakFromUrl(clean, template)
            return
        }

        speakWithDeviceTts(clean, flush)
    }

    private fun speakWithDeviceTts(text: String, flush: Boolean) {
        val engine = tts ?: return
        if (!isReady) return

        val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val chunks = splitIntoNaturalPhrases(text)

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {}
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {}
        })

        chunks.forEachIndexed { index, phrase ->
            val utteranceId = "maya_utt_${System.currentTimeMillis()}_$index"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                engine.also { mayaNormalizeVoice(it) }.speak(phrase, if (index == 0) queueMode else TextToSpeech.QUEUE_ADD, null, utteranceId)
            } else {
                @Suppress("DEPRECATION")
                engine.also { mayaNormalizeVoice(it) }.speak(phrase, if (index == 0) queueMode else TextToSpeech.QUEUE_ADD, null)
            }
        }
    }

    private fun splitIntoNaturalPhrases(text: String): List<String> {
        return text
            .split(Regex("(?<=[।.!?,\n])\\s*"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf(text) }
    }

    private fun speakFromUrl(text: String, template: String) {
        ioExecutor.execute {
            try {
                val encoded = URLEncoder.encode(text, "UTF-8")
                val urlStr = if (template.contains("%s")) template.format(encoded) else "$template$encoded"
                val cacheFile = File(context.cacheDir, "maya_tts_${urlStr.hashCode()}.mp3")

                if (!cacheFile.exists() || cacheFile.length() == 0L) {
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 12000
                        requestMethod = "GET"
                    }
                    conn.inputStream.use { input ->
                        FileOutputStream(cacheFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    conn.disconnect()
                }

                playAudioFile(cacheFile)
            } catch (_: Exception) {
                speakWithDeviceTts(text, flush = true)
            }
        }
    }

    private fun playAudioFile(file: File) {
        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { mp ->
                    mp.release()
                    if (mediaPlayer === mp) mediaPlayer = null
                }
                prepare()
                start()
            }
        } catch (_: Exception) {
            speakWithDeviceTts("एक सेकंड", flush = true)
        }
    }

    fun stop() {
        tts?.stop()
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        isReady = false
        ioExecutor.shutdownNow()
    }
}
