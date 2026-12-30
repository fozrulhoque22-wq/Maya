package com.maya.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import java.util.Locale

class CallHelper(private val svc: MayaService) {
    private val h = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var ringing = false
    private var num = ""
    private var registered = false
    private var answered = false
    private val lastSms = HashMap<String, Long>()

    init {
        tts = TextToSpeech(svc) { s ->
            if (s == TextToSpeech.SUCCESS) {
                tts?.language = Locale("hi", "IN")
                ready = true
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            val st = i?.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            if (st == TelephonyManager.EXTRA_STATE_RINGING) {
                @Suppress("DEPRECATION")
                val n = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: ""
                if (n.isNotEmpty()) num = n
                if (!ringing) {
                    ringing = true
                    h.postDelayed({ announce() }, 1200)
                }
            } else {
                val wasRinging = ringing
                val n = num
                ringing = false
                num = ""
                svc.endCallListen()
                if (st == TelephonyManager.EXTRA_STATE_OFFHOOK) answered = true
                if (st == TelephonyManager.EXTRA_STATE_IDLE) {
                    if (wasRinging && !answered) onMissed(n)
                    answered = false
                }
            }
        }
    }

    fun register() {
        if (registered) return
        val f = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            svc.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        } else {
            svc.registerReceiver(receiver, f)
        }
        registered = true
    }

    fun shutdown() {
        try { if (registered) svc.unregisterReceiver(receiver) } catch (_: Exception) {}
        registered = false
        try { tts?.shutdown() } catch (_: Exception) {}
    }

    private fun speak(t: String) {
        Thread {
            val r = HumanVoice.speak(svc, t)
            if (r == 0 && ready) {
                HumanVoice.lastEnd = System.currentTimeMillis() + 5000
                h.post { tts?.also { mayaNormalizeVoice(it) }?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "call") }
            }
        }.start()
    }

    private fun lookupName(number: String): String? {
        if (number.isEmpty()) return null
        if (svc.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            var name: String? = null
            svc.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
            name
        } catch (_: Exception) { null }
    }

    private fun announce() {
        if (!ringing) return
        val hasLog = svc.checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
        val text: String
        if (!hasLog) {
            text = "कॉल आ रहा है। नंबर देखने के लिए माया को कॉल लॉग की अनुमति दो। उठाऊँ या काट दूँ?"
        } else {
            val name0 = lookupName(num)
            val name = if (name0 != null && !Regex("[+\\d\\s()-]{5,}").matches(name0)) name0 else null
            text = if (name != null) {
                name + " का कॉल आ रहा है। उठाऊँ या काट दूँ?"
            } else {
                "एक अननोन नंबर से कॉल आ रहा है। उठाऊँ या काट दूँ?"
            }
        }
        speak(text)
        svc.beginCallListen()
    }

    fun isRinging(): Boolean = ringing

    fun decide(d: String) {
        if (!ringing) return
        if (d.contains("ANSWER")) answer() else if (d.contains("REJECT")) reject()
    }

    private fun onMissed(n: String) {
        Thread {
            val name0 = lookupName(n)
            val name = if (name0 != null && !Regex("[+\\d\\s()-]{5,}").matches(name0)) name0 else null
            speak((name ?: "एक अननोन नंबर") + " का कॉल छूट गया।")
            val sp = svc.getSharedPreferences("m", 0)
            if (!sp.getBoolean("msms", false)) return@Thread
            if (n.filter { it.isDigit() }.length < 8) return@Thread
            if (name == null && !sp.getBoolean("msmsAll", false)) return@Thread
            if (svc.checkSelfPermission(android.Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return@Thread
            val now = System.currentTimeMillis()
            synchronized(lastSms) {
                val t = lastSms[n]
                if (t != null && now - t < 1800000L) return@Thread
                lastSms[n] = now
            }
            val text = sp.getString("msmsText", null)
                ?: "नमस्ते, मैं अभी फ़ोन नहीं उठा पा रहा हूँ। थोड़ी देर में आपसे बात करता हूँ। (माया AI सहायक की ओर से)"
            try {
                val sm = svc.getSystemService(android.telephony.SmsManager::class.java)
                val parts = sm.divideMessage(text)
                if (parts.size > 1) {
                    sm.sendMultipartTextMessage(n, null, parts, null, null)
                } else {
                    sm.sendTextMessage(n, null, text, null, null)
                }
            } catch (_: Exception) {}
        }.start()
    }

    fun onSpoken(text: String, key: String): Boolean {
        if (!ringing || key != "text") return false
        if (HumanVoice.playing || System.currentTimeMillis() < HumanVoice.lastEnd + 1500) return false
        val t = text.lowercase().trim()
        if (t.isEmpty() || t.split(" ").size > 5) return false
        val no = listOf("काट", "कट", "kaat", "reject", "रिजेक्ट", "मत उठा")
        val yes = listOf("उठा", "utha")
        if (no.any { t.contains(it) }) {
            reject()
            return true
        }
        if (yes.any { t.contains(it) }) {
            answer()
            return true
        }
        return false
    }

    private fun answer() {
        ringing = false
        if (svc.checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            speak("कॉल उठाने की अनुमति दो")
            return
        }
        try {
            (svc.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).acceptRingingCall()
        } catch (_: Exception) {
            speak("कॉल नहीं उठा पाई")
        }
    }

    private fun reject() {
        ringing = false
        if (svc.checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            speak("कॉल काटने की अनुमति दो")
            return
        }
        try {
            (svc.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).endCall()
        } catch (_: Exception) {
            speak("कॉल नहीं काट पाई")
        }
    }
}
