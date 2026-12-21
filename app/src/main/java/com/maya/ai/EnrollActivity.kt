package com.maya.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

class EnrollActivity : Activity() {
    private fun mark(cur: Double, v: Double): String = if (Math.abs(cur - v) < 0.001) "  [chuna hua]" else ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val have = VoiceLock.loadRef(this) != null
        val on = VoiceLock.lockOn(this)
        val thr = VoiceLock.thr(this)
        val items = arrayOf(
            "Meri awaaz yaad karao (15 second bolna)" + (if (have) "  [yaad hai]" else ""),
            "Awaaz lock: " + (if (on) "ON (band karne ke liye dabao)" else "OFF (chalu karne ke liye dabao)"),
            "Sakhti: Sakht (0.40)" + mark(thr, 0.40),
            "Sakhti: Normal (0.50)" + mark(thr, 0.50),
            "Sakhti: Dheela (0.65)" + mark(thr, 0.65),
            "Yaad ki hui awaaz mita do"
        )
        AlertDialog.Builder(this)
            .setTitle("Meri awaaz ka lock")
            .setItems(items) { _, w -> act(w) }
            .setNegativeButton("Band karo") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun act(w: Int) {
        when (w) {
            0 -> {
                startService(Intent(this, MayaService::class.java).setAction(MayaService.ACT_ENROLL))
                Toast.makeText(this, "अब 15 सेकंड तक कुछ भी बोलते रहो, जैसे अपना दिन बताओ।", Toast.LENGTH_LONG).show()
            }
            1 -> VoiceLock.setLock(this, !VoiceLock.lockOn(this))
            2 -> VoiceLock.setThr(this, 0.40)
            3 -> VoiceLock.setThr(this, 0.50)
            4 -> VoiceLock.setThr(this, 0.65)
            5 -> VoiceLock.clear(this)
        }
        finish()
    }
}
