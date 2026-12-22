package com.maya.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.widget.Toast
import kotlin.concurrent.thread

class VoiceActivity : Activity() {
    companion object {
        private val gNames = arrayOf(
            "Leda (नेचुरल, लड़की, जवान)", "Kore (नेचुरल, लड़की, पक्की)", "Aoede (नेचुरल, लड़की, हल्की)",
            "Zephyr (नेचुरल, लड़की, चमकदार)", "Sulafat (नेचुरल, लड़की, गर्मजोशी)", "Achernar (नेचुरल, लड़की, नरम)",
            "Puck (नेचुरल, लड़का, खुशमिज़ाज)", "Charon (नेचुरल, लड़का, समझदार)"
        )
        private val gIds = arrayOf("Leda", "Kore", "Aoede", "Zephyr", "Sulafat", "Achernar", "Puck", "Charon")
        private const val SAMPLE = "नमस्ते, मैं माया हूँ। अब मैं हमेशा इसी आवाज़ में बात करूँगी।"
    }

    private var tts: TextToSpeech? = null
    private var voices: List<Voice> = emptyList()
    private var shown = false

    private fun qText(q: Int): String = when {
        q >= 400 -> "बहुत अच्छी"
        q >= 300 -> "अच्छी"
        q >= 200 -> "ठीक"
        else -> "सादी"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(applicationContext) { s ->
            if (s == TextToSpeech.SUCCESS) {
                tts?.let { voices = HumanVoice.systemVoices(it) }
            }
            runOnUiThread { show() }
        }
        Handler(Looper.getMainLooper()).postDelayed({ show() }, 3500)
    }

    private fun show() {
        if (shown || isFinishing) return
        shown = true
        val sp = getSharedPreferences("m", 0)
        val labels = ArrayList<String>()
        val kinds = ArrayList<String>()
        for (v in voices) {
            labels.add("फ़ोन की आवाज़: " + v.name + " · " +
                (if (v.isNetworkConnectionRequired) "इंटरनेट" else "ऑफ़लाइन") + " · " + qText(v.quality))
            kinds.add("S:" + v.name)
        }
        for (i in gIds.indices) {
            labels.add("Gemini " + gNames[i] + " (रोज़ कम चलती है)")
            kinds.add("G:" + gIds[i])
        }
        labels.add("और आवाज़ें डाउनलोड करो (फ़ोन की सेटिंग)")
        kinds.add("X:more")

        var sel = 0
        val mode = HumanVoice.mode(this)
        if (mode == "natural") {
            val i = kinds.indexOf("G:" + HumanVoice.voiceName(this))
            if (i >= 0) sel = i
        } else {
            val i = kinds.indexOf("S:" + (sp.getString("sv", "") ?: ""))
            if (i >= 0) sel = i
        }
        if (voices.isEmpty() && mode != "natural") sel = 0

        AlertDialog.Builder(this)
            .setTitle("Maya ki awaaz chuno")
            .setSingleChoiceItems(labels.toTypedArray(), sel) { _, w ->
                sel = w
                val k = kinds[w]
                if (k.startsWith("S:")) {
                    val v = voices.firstOrNull { it.name == k.substring(2) }
                    if (v != null) {
                        tts?.stop()
                        tts?.voice = v
                        tts?.speak(SAMPLE, TextToSpeech.QUEUE_FLUSH, null, "pv")
                    }
                }
            }
            .setPositiveButton("Save") { _, _ ->
                save(kinds[sel])
            }
            .setNeutralButton("Meri awaaz lock") { _, _ ->
                try {
                    startActivity(Intent().setClassName(this, "com.maya.ai.EnrollActivity"))
                } catch (_: Exception) {
                    Toast.makeText(this, "Voice lock abhi nahi laga hai", Toast.LENGTH_LONG).show()
                }
                finish()
            }
            .setNegativeButton("Band karo") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun save(kind: String) {
        val e = getSharedPreferences("m", 0).edit()
        if (kind == "X:more") {
            try {
                startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                Toast.makeText(this, "Settings mein Text-to-speech output kholo", Toast.LENGTH_LONG).show()
            }
            finish()
            return
        }
        if (kind.startsWith("S:")) {
            e.putString("vm", "system").putString("sv", kind.substring(2))
        } else {
            e.putString("vm", "natural").putString("vv", kind.substring(2))
        }
        e.apply()
        val app = applicationContext
        thread {
            val r = HumanVoice.speak(app, SAMPLE)
            Handler(Looper.getMainLooper()).post {
                val msg = if (HumanVoice.lastEngine.isNotEmpty()) "Awaaz: " + HumanVoice.lastEngine else "Awaaz save ho gayi"
                Toast.makeText(app, if (r == 0) "Awaaz nahi chali, phone ki Text-to-speech check karo" else msg, Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    override fun onDestroy() {
        try { tts?.shutdown() } catch (_: Exception) {}
        super.onDestroy()
    }
}
