package com.maya.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object HumanVoice {
    private val MODELS = listOf("gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")
    private const val RATE = 24000

    @Volatile private var gen = 0
    @Volatile private var track: AudioTrack? = null
    @Volatile private var okModel: String? = null
    @Volatile private var found: List<String> = emptyList()
    @Volatile private var discovered = false
    @Volatile private var blockedUntil = 0L
    @Volatile var playing = false
    @Volatile var lastEnd = 0L
    @Volatile var lastError = ""
    @Volatile var lastEngine = ""

    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    @Volatile private var ttsInitStarted = false

    private fun sp(ctx: Context) = ctx.getSharedPreferences("m", 0)

    // "system" = phone ki chuni hui awaaz (hamesha wahi), "natural" = Gemini ki awaaz
    fun mode(ctx: Context): String {
        val s = sp(ctx)
        if (!s.getBoolean("vmig3", false)) {
            s.edit().putString("vm", "system").putBoolean("vmig3", true).apply()
        }
        return if ((s.getString("vm", "system") ?: "system") == "natural") "natural" else "system"
    }

    fun voiceName(ctx: Context): String = sp(ctx).getString("vv", "Leda") ?: "Leda"

    fun stop() {
        gen++
        try { track?.stop() } catch (_: Exception) {}
        try { tts?.stop() } catch (_: Exception) {}
    }

    // 0 = koi awaaz nahi chali (fallback), 1 = poori bol di, 2 = beech mein roki gayi
    fun speak(ctx: Context, text: String): Int {
        if (text.isBlank()) return 2
        val my = ++gen
        if (mode(ctx) == "natural" && System.currentTimeMillis() >= blockedUntil) {
            val pcm = fetch(ctx, text)
            if (my != gen) return 2
            if (pcm != null) {
                lastEngine = "Gemini awaaz (" + voiceName(ctx) + ")"
                return if (play(pcm, my)) 1 else 2
            }
        }
        if (my != gen) return 2
        return speakSystem(ctx, text, my)
    }

    // ---------------- phone ki awaaz ----------------
    fun systemVoices(t: TextToSpeech): List<Voice> {
        return try {
            (t.voices ?: emptySet<Voice>())
                .filter { it.locale.language == "hi" }
                .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired })
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun ensureTts(ctx: Context): TextToSpeech? {
        if (ttsReady) return tts
        val app = ctx.applicationContext
        if (!ttsInitStarted) {
            ttsInitStarted = true
            val latch = CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                tts = TextToSpeech(app) { s ->
                    if (s == TextToSpeech.SUCCESS) ttsReady = true else ttsInitStarted = false
                    latch.countDown()
                }
            }
            latch.await(4, TimeUnit.SECONDS)
        } else {
            var i = 0
            while (!ttsReady && i < 40) {
                Thread.sleep(100)
                i++
            }
        }
        return if (ttsReady) tts else null
    }

    private fun applyVoice(ctx: Context, t: TextToSpeech) {
        try {
            t.language = Locale("hi", "IN")
            val want = sp(ctx).getString("sv", "") ?: ""
            val all = systemVoices(t)
            val pick = all.firstOrNull { it.name == want } ?: all.firstOrNull()
            if (pick != null) t.voice = pick
            t.setSpeechRate(sp(ctx).getFloat("rate", 0.97f))
            t.setPitch(sp(ctx).getFloat("pitch", 1.0f))
        } catch (_: Exception) {}
    }

    private fun speakSystem(ctx: Context, text: String, my: Int): Int {
        val t = ensureTts(ctx) ?: return 0
        applyVoice(ctx, t)
        val latch = CountDownLatch(1)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { latch.countDown() }
            override fun onError(id: String?) { latch.countDown() }
        })
        lastEngine = "Phone ki awaaz (" + (t.voice?.name ?: "default") + ")"
        playing = true
        try {
            if (t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hv" + my) == TextToSpeech.ERROR) return 0
            var waited = 0
            while (waited < 60000 && my == gen) {
                if (latch.await(100, TimeUnit.MILLISECONDS)) break
                waited += 100
            }
            if (my != gen) t.stop()
        } finally {
            playing = false
            lastEnd = System.currentTimeMillis()
        }
        return if (my == gen) 1 else 2
    }

    // ---------------- Gemini ki natural awaaz (optional) ----------------
    private fun cacheFile(ctx: Context, voice: String, text: String): File {
        val d = File(ctx.filesDir, "vcache")
        d.mkdirs()
        val h = MessageDigest.getInstance("SHA-1").digest((voice + "|" + text).toByteArray())
        val name = h.joinToString("") { "%02x".format(it) }.take(20) + ".pcm"
        return File(d, name)
    }

    private fun prune(dir: File?) {
        val fs = dir?.listFiles() ?: return
        if (fs.size > 150) {
            fs.sortedBy { it.lastModified() }.take(fs.size - 150).forEach { it.delete() }
        }
    }

    private fun fetch(ctx: Context, text: String): ByteArray? {
        val voice = voiceName(ctx)
        val cf = cacheFile(ctx, voice, text)
        try {
            if (cf.exists() && cf.length() > 2000) return cf.readBytes()
        } catch (_: Exception) {}
        val key = sp(ctx).getString("k", "") ?: ""
        if (key.isEmpty()) {
            lastError = "API key khaali hai"
            return null
        }
        val first = okModel?.let { listOf(it) } ?: MODELS
        var pcm = tryModels(ctx, key, text, first)
        if (pcm == null && !discovered && System.currentTimeMillis() >= blockedUntil) {
            discovered = true
            found = discover(key)
            val extra = found.filter { it !in MODELS }
            if (extra.isNotEmpty()) pcm = tryModels(ctx, key, text, extra)
        }
        if (pcm != null && text.length <= 70) {
            try {
                cf.writeBytes(pcm)
                prune(cf.parentFile)
            } catch (_: Exception) {}
        }
        return pcm
    }

    private fun tryModels(ctx: Context, key: String, text: String, order: List<String>): ByteArray? {
        for (model in order) {
            for (attempt in 0..1) {
                val r: Pair<ByteArray?, Int> = try {
                    fetchOne(ctx, key, model, text)
                } catch (e: Exception) {
                    lastError = "network: " + e.message
                    Pair(null, -1)
                }
                if (r.first != null) {
                    okModel = model
                    return r.first
                }
                val code = r.second
                if (code == 429) {
                    blockedUntil = System.currentTimeMillis() + 3600000L
                    lastError = "Gemini awaaz ki limit poori (429), 1 ghante phone ki awaaz"
                    return null
                }
                if (code == -1) {
                    blockedUntil = System.currentTimeMillis() + 120000L
                    return null
                }
                if (code >= 500) {
                    Thread.sleep(700)
                    continue
                }
                break
            }
        }
        return null
    }

    private fun fetchOne(ctx: Context, key: String, model: String, text: String): Pair<ByteArray?, Int> {
        val prompt = "Say in a warm, natural, conversational voice, like a real person talking to a close friend: " + text
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName(ctx))))))
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 8000
        c.readTimeout = 25000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", key)
        c.doOutput = true
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) {
            lastError = model + " error " + code
            return Pair(null, code)
        }
        val txt = c.inputStream.bufferedReader().readText()
        val parts = JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            val inl = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
            if (inl != null) return Pair(Base64.decode(inl.getString("data"), Base64.DEFAULT), code)
        }
        lastError = model + ": audio nahi aaya"
        return Pair(null, 0)
    }

    private fun discover(key: String): List<String> {
        return try {
            val c = URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200").openConnection() as HttpURLConnection
            c.setRequestProperty("x-goog-api-key", key)
            c.connectTimeout = 8000
            c.readTimeout = 15000
            if (c.responseCode !in 200..299) return emptyList()
            val arr = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("models") ?: return emptyList()
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val name = o.optString("name", "").removePrefix("models/")
                val m = o.optJSONArray("supportedGenerationMethods")
                var gc = false
                if (m != null) {
                    for (k in 0 until m.length()) {
                        if (m.optString(k) == "generateContent") gc = true
                    }
                }
                if (name.contains("tts") && gc) out.add(name)
            }
            out.sortedBy { if (it.contains("flash")) 0 else 1 }
        } catch (e: Exception) {
            emptyList()
        }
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

fun mayaNormalizeVoice(
    tts: android.speech.tts.TextToSpeech?,
    rate: Float = 0.95f,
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
                    if (v.quality >= android.speech.tts.Voice.QUALITY_VERY_HIGH) score += 25
                    else if (v.quality >= android.speech.tts.Voice.QUALITY_HIGH) score += 15
                    if (name.contains("local") && v.quality < android.speech.tts.Voice.QUALITY_HIGH) score -= 20
                    score
                }
            if (chosen != null) {
                try { t.voice = chosen } catch (_: Exception) {}
            }
        }
        val safeRate = rate.coerceIn(0.88f, 1.02f)
        val safePitch = pitch.coerceIn(0.90f, 1.05f)
        t.setSpeechRate(safeRate)
        t.setPitch(safePitch)
    } catch (_: Exception) {}
}
