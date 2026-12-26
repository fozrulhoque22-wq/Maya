package com.maya.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class MayaRoutine(
    val id: String,
    val name: String,
    val timeHHmm: String,
    val command: String,
    val enabled: Boolean = true
)

class RoutineStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("maya_routines", Context.MODE_PRIVATE)
    private val key = "routines_json"

    fun all(): List<MayaRoutine> {
        val raw = prefs.getString(key, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val out = mutableListOf<MayaRoutine>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                MayaRoutine(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    timeHHmm = o.optString("time"),
                    command = o.optString("command"),
                    enabled = o.optBoolean("enabled", true)
                )
            )
        }
        return out
    }

    fun upsert(routine: MayaRoutine) {
        val current = all().filterNot { it.id == routine.id }.toMutableList()
        current.add(routine)
        save(current)
    }

    fun remove(id: String) {
        save(all().filterNot { it.id == id })
    }

    fun dueAt(timeHHmm: String): List<MayaRoutine> =
        all().filter { it.enabled && it.timeHHmm == timeHHmm }

    private fun save(items: List<MayaRoutine>) {
        val arr = JSONArray()
        for (r in items) {
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("time", r.timeHHmm)
                    .put("command", r.command)
                    .put("enabled", r.enabled)
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
