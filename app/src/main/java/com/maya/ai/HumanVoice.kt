package com.maya.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object HumanVoice {
    private val MODELS = listOf("gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")
    private const val RATE = 24000

    @Volatile private var gen = 0
    @Volatile private var track: AudioTrack? = null
    @Volatile private var okModel: String? = null
    @Volatile var playing = false
    @Volatile var lastEnd = 0L
    @Volatile var lastError = ""

    fun stop() {
        gen++
        try { track?.stop() } catch (_: Exception) {}
    }

    fun voiceName(ctx: Context): String =
        ctx.getSharedPreferences("m", 0).getString("vv", "Leda") ?: "Leda"

    // 0 = Gemini awaaz nahi chali (fallback chalao), 1 = poori bol di, 2 = beech mein roki gayi
    fun speak(ctx: Context, text: String): Int {
        val mode = ctx.getSharedPreferences("m", 0).getString("vm", "fast") ?: "fast"
        if (mode != "natural") return 0
        val my = ++gen
        val pcm = fetch(ctx, text) ?: return 0
        if (my != gen) return 2
        return if (play(pcm, my)) 1 else 2
    }

    private fun fetch(ctx: Context, text: String): ByteArray? {
        val key = ctx.getSharedPreferences("m", 0).getString("k", "") ?: ""
        if (key.isEmpty() || text.isBlank()) {
            lastError = "API key ya text khaali hai"
            return null
        }
        val ok = okModel
        val order = if (ok != null) listOf(ok) else MODELS
        for (model in order) {
            val r = try {
                fetchOne(ctx, key, model, text)
            } catch (e: Exception) {
                lastError = "network: " + e.message
                null
            }
            if (r != null) {
                okModel = model
                return r
            }
        }
        return null
    }

    private fun fetchOne(ctx: Context, key: String, model: String, text: String): ByteArray? {
        val prompt = "Say this in a warm, natural, friendly voice like a caring real person: " + text
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName(ctx))))))
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 15000
        c.readTimeout = 40000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", key)
        c.doOutput = true
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode !in 200..299) {
            lastError = model + " error " + c.responseCode
            return null
        }
        val txt = c.inputStream.bufferedReader().readText()
        val parts = JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            val inl = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
            if (inl != null) return Base64.decode(inl.getString("data"), Base64.DEFAULT)
        }
        lastError = model + ": audio nahi aaya"
        return null
    }

    private fun play(pcm: ByteArray, my: Int): Boolean {
        val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, pcm.size))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track = t
        playing = true
        try {
            t.write(pcm, 0, pcm.size)
            t.play()
            val total = (pcm.size / 2) * 1000L / RATE
            var waited = 0L
            while (waited < total + 150 && my == gen) {
                Thread.sleep(50)
                waited += 50
            }
        } finally {
            try { t.stop() } catch (_: Exception) {}
            try { t.release() } catch (_: Exception) {}
            if (track === t) track = null
            playing = false
            lastEnd = System.currentTimeMillis()
        }
        return my == gen
    }
}
