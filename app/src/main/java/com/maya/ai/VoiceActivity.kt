package com.maya.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.widget.Toast
import java.util.Locale
import kotlin.concurrent.thread

class VoiceActivity : Activity() {
    companion object {
        private var keep: TextToSpeech? = null
        private val names = arrayOf(
            "तेज़ आवाज़ (Google, फ़ौरन बोलती है)",
            "Leda (नेचुरल, लड़की, जवान)",
            "Kore (नेचुरल, लड़की, पक्की)",
            "Aoede (नेचुरल, लड़की, हल्की)",
            "Zephyr (नेचुरल, लड़की, चमकदार)",
            "Sulafat (नेचुरल, लड़की, गर्मजोशी)",
            "Achernar (नेचुरल, लड़की, नरम)",
            "Vindemiatrix (नेचुरल, लड़की, शांत)",
            "Puck (नेचुरल, लड़का, खुशमिज़ाज)",
            "Charon (नेचुरल, लड़का, समझदार)",
            "Achird (नेचुरल, लड़का, दोस्ताना)"
        )
        private val ids = arrayOf("", "Leda", "Kore", "Aoede", "Zephyr", "Sulafat", "Achernar", "Vindemiatrix", "Puck", "Charon", "Achird")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sp = getSharedPreferences("m", 0)
        val mode = sp.getString("vm", "fast") ?: "fast"
        val cur = sp.getString("vv", "Leda") ?: "Leda"
        var sel = if (mode != "natural") 0 else maxOf(0, ids.indexOf(cur))
        AlertDialog.Builder(this)
            .setTitle("Maya ki awaaz chuno")
            .setSingleChoiceItems(names, sel) { _, w -> sel = w }
            .setPositiveButton("Save aur sunao") { _, _ ->
                save(sel)
                finish()
            }
            .setNeutralButton("Meri awaaz lock") { _, _ ->
                startActivity(android.content.Intent(this, EnrollActivity::class.java))
                finish()
            }
            .setNegativeButton("Band karo") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun save(i: Int) {
        val e = getSharedPreferences("m", 0).edit()
        if (ids[i].isEmpty()) {
            e.putString("vm", "fast")
        } else {
            e.putString("vm", "natural")
            e.putString("vv", ids[i])
        }
        e.apply()
        sample(applicationContext)
    }

    private fun sample(app: Context) {
        thread {
            val text = "नमस्ते, मैं माया हूँ। अब मैं इस आवाज़ में बोलूँगी।"
            val r = HumanVoice.speak(app, text)
            if (r == 0) {
                val natural = app.getSharedPreferences("m", 0).getString("vm", "fast") == "natural"
                Handler(Looper.getMainLooper()).post {
                    if (natural) {
                        Toast.makeText(app, "नेचुरल आवाज़ नहीं चली: " + HumanVoice.lastError, Toast.LENGTH_LONG).show()
                    }
                    keep = TextToSpeech(app) { s ->
                        if (s == TextToSpeech.SUCCESS) {
                            keep?.language = Locale("hi", "IN")
                            try {
                                val v = keep?.voices?.filter { it.locale.language == "hi" }?.maxByOrNull { it.quality }
                                if (v != null) keep?.voice = v
                            } catch (_: Exception) {}
                            keep?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sample")
                        }
                    }
                }
            }
        }
    }
}
