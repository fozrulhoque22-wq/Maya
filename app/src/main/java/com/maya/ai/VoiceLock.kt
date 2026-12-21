package com.maya.ai

import android.content.Context
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import kotlin.concurrent.thread

object VoiceLock {
    @Volatile private var spk: Any? = null
    @Volatile var status = "voice lock: shuru nahi hua"

    fun init(ctx: Context) {
        if (spk != null) return
        val app = ctx.applicationContext
        thread {
            try {
                val sync = StorageService::class.java.getMethod(
                    "sync", Context::class.java, String::class.java, String::class.java
                )
                val path = sync.invoke(null, app, "model-spk", "model-spk") as String
                val cls = Class.forName("org.vosk.SpeakerModel")
                spk = cls.getConstructor(String::class.java).newInstance(path)
                status = "voice lock: tayyar"
            } catch (e: Throwable) {
                status = "voice lock chalu nahi hua: " + (e.cause?.message ?: e.message)
            }
        }
    }

    // awaaz ka "nishan" (x-vector) aur kitne frame the
    fun embed(model: Model, pcm: ByteArray): Pair<DoubleArray, Int>? {
        val sm = spk ?: return null
        return try {
            val ctor = Recognizer::class.java.getConstructor(
                Model::class.java, Float::class.javaPrimitiveType, Class.forName("org.vosk.SpeakerModel")
            )
            val rec = ctor.newInstance(model, 16000f, sm) as Recognizer
            try {
                var i = 0
                while (i < pcm.size) {
                    val n = minOf(3200, pcm.size - i)
                    rec.acceptWaveForm(pcm.copyOfRange(i, i + n), n)
                    i += n
                }
                val j = JSONObject(rec.finalResult)
                val arr = j.optJSONArray("spk")
                if (arr == null) {
                    status = "voice lock: awaaz ka nishan nahi mila"
                    null
                } else {
                    Pair(DoubleArray(arr.length()) { arr.getDouble(it) }, j.optInt("spk_frames", 0))
                }
            } finally {
                try { rec.close() } catch (_: Exception) {}
            }
        } catch (e: Throwable) {
            status = "voice lock error: " + (e.cause?.message ?: e.message)
            null
        }
    }

    fun dist(a: DoubleArray, b: DoubleArray): Double {
        val n = minOf(a.size, b.size)
        var d = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in 0 until n) {
            d += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        if (na == 0.0 || nb == 0.0) return 1.0
        return 1.0 - d / (Math.sqrt(na) * Math.sqrt(nb))
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences("m", 0)

    fun saveRef(ctx: Context, v: DoubleArray) {
        sp(ctx).edit().putString("spk", v.joinToString(",")).putBoolean("lock", true).apply()
    }

    fun loadRef(ctx: Context): DoubleArray? {
        val s = sp(ctx).getString("spk", null) ?: return null
        return try {
            s.split(",").map { it.toDouble() }.toDoubleArray()
        } catch (_: Exception) {
            null
        }
    }

    fun clear(ctx: Context) {
        sp(ctx).edit().remove("spk").apply()
    }

    fun lockOn(ctx: Context): Boolean = sp(ctx).getBoolean("lock", true)

    fun setLock(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean("lock", on).apply()
    }

    fun thr(ctx: Context): Double = sp(ctx).getFloat("spkthr", 0.50f).toDouble()

    fun setThr(ctx: Context, v: Double) {
        sp(ctx).edit().putFloat("spkthr", v.toFloat()).apply()
    }
}
