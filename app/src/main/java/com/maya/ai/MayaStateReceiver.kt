package com.maya.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.provider.Settings

class MayaStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val prefs = context.applicationContext.getSharedPreferences("maya_state_prefs", Context.MODE_PRIVATE)

        when (action) {
            Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                val isOn = intent.getBooleanExtra("state", false)
                    || Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
                val lastState = if (prefs.contains("last_airplane")) prefs.getBoolean("last_airplane", !isOn) else null
                if (lastState != isOn) {
                    prefs.edit().putBoolean("last_airplane", isOn).apply()
                    val msg = if (isOn) {
                        "फ्लाइट मोड ऑन हो गया, अभी नेट नहीं चलेगा।"
                    } else {
                        "फ्लाइट मोड ऑफ हो गया।"
                    }
                    speakState(context, msg)
                }
            }

            Intent.ACTION_POWER_CONNECTED -> {
                if (prefs.getBoolean("charging_announced", false)) return
                val pct = readBatteryPercent(context, intent)
                prefs.edit()
                    .putBoolean("is_charging", true)
                    .putBoolean("charging_announced", true)
                    .apply()
                val msg = if (pct in 0..100) {
                    "चार्ज पर लग गया, अभी $pct परसेंट है।"
                } else {
                    "चार्ज पर लग गया।"
                }
                speakState(context, msg)
            }

            Intent.ACTION_POWER_DISCONNECTED -> {
                val pct = readBatteryPercent(context, intent)
                prefs.edit()
                    .putBoolean("is_charging", false)
                    .putBoolean("charging_announced", false)
                    .apply()
                val msg = if (pct in 0..100) {
                    "चार्ज से हट गया है, अभी $pct परसेंट है।"
                } else {
                    "चार्ज से हट गया है।"
                }
                speakState(context, msg)
            }
        }
    }

    private fun readBatteryPercent(context: Context, intent: Intent?): Int {
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level >= 0 && scale > 0) {
            return (level * 100) / scale
        }
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val prop = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        return if (prop in 0..100) prop else -1
    }

    private fun speakState(context: Context, msg: String) {
        val appCtx = context.applicationContext
        HumanVoice.speakOnlineFirst(appCtx, msg) {
            try {
                HumanVoice.speak(appCtx, msg, "state_alert")
            } catch (_: Exception) {}
        }
    }
}
