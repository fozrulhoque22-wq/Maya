package com.maya.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale

class MayaStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        watch(app)
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val msg = when (intent?.action) {
            Intent.ACTION_POWER_CONNECTED -> "चार्ज पर लग गया, अभी $pct परसेंट है।"
            Intent.ACTION_POWER_DISCONNECTED -> "चार्ज से हट गया, अभी $pct परसेंट है।"
            Intent.ACTION_AIRPLANE_MODE_CHANGED ->
                if (intent.getBooleanExtra("state", false)) "फ्लाइट मोड ऑन हो गया।"
                else "फ्लाइट मोड ऑफ हो गया।"
            else -> return
        }
        val pending = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({ pending?.finish() }, 6000)
        speak(app, msg)
    }

    companion object {
        private var tts: TextToSpeech? = null
        private var ready = false
        private var lastMsg = ""
        private var lastTime = 0L
        private var watching = false
        private var fullSaid = false
        private var lowSaid = false

        private fun watch(app: Context) {
            if (watching) return
            watching = true
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                    if (level < 0 || scale <= 0) return
                    val pct = level * 100 / scale
                    val charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                    if (!charging) fullSaid = false
                    if (charging || pct > 15) lowSaid = false
                    if (charging && pct >= 100 && !fullSaid) {
                        fullSaid = true
                        speak(app, "चार्ज पूरा हो गया, अब निकाल लो।")
                    }
                    if (!charging && pct <= 15 && !lowSaid) {
                        lowSaid = true
                        speak(app, "बैटरी कम है, चार्ज पर लगा दो।")
                    }
                }
            }, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }

        private fun speak(app: Context, msg: String) {
            val now = System.currentTimeMillis()
            if (msg == lastMsg && now - lastTime < 3000) return
            lastMsg = msg
            lastTime = now
            if (ready) say()
            else if (tts == null) {
                tts = TextToSpeech(app, { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ready = true
                        say()
                    } else tts = null
                }, "com.google.android.tts")
            }
        }

        private fun say() {
            val t = tts ?: return
            t.language = Locale("hi", "IN")
            mayaNormalizeVoice(t)
            t.speak(lastMsg, TextToSpeech.QUEUE_FLUSH, null, "state")
        }
    }
}
