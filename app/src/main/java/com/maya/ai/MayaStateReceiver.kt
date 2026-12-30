package com.maya.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale

class MayaStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val msg = when (intent?.action) {
            Intent.ACTION_POWER_CONNECTED ->
                "चार्ज पर लग गया, अभी ${percent(context)} परसेंट है।"
            Intent.ACTION_POWER_DISCONNECTED ->
                "चार्ज से हट गया, अभी ${percent(context)} परसेंट है।"
            Intent.ACTION_AIRPLANE_MODE_CHANGED ->
                if (intent.getBooleanExtra("state", false)) "फ्लाइट मोड ऑन हो गया।"
                else "फ्लाइट मोड ऑफ हो गया।"
            else -> return
        }

        val now = System.currentTimeMillis()
        if (msg == lastMsg && now - lastTime < 3000) return
        lastMsg = msg
        lastTime = now

        val pending = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({ pending?.finish() }, 6000)

        if (ready) say()
        else if (tts == null) {
            tts = TextToSpeech(context.applicationContext, { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    say()
                } else tts = null
            }, "com.google.android.tts")
        }
    }

    private fun percent(context: Context): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }

    private fun say() {
        val t = tts ?: return
        t.language = Locale("hi", "IN")
        mayaNormalizeVoice(t)
        t.speak(lastMsg, TextToSpeech.QUEUE_FLUSH, null, "state")
    }

    companion object {
        private var tts: TextToSpeech? = null
        private var ready = false
        private var lastMsg = ""
        private var lastTime = 0L
    }
}
