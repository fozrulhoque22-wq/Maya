package com.maya.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class MemoryStore(context: Context) {

    private val file: File = File(context.filesDir, "maya_memory.json")

    data class MemoryEntry(
        val category: String, // e.g., "person", "preference", "note"
        val key: String,
        val value: String,
        val updatedAt: Long = System.currentTimeMillis()
    )

    private fun loadRoot(): JSONObject {
        if (!file.exists()) {
            return JSONObject().put("entries", JSONArray())
        }
        return try {
            val text = file.readText(Charsets.UTF_8)
            val root = JSONObject(text)
            if (!root.has("entries")) root.put("entries", JSONArray())
            root
        } catch (_: Exception) {
            JSONObject().put("entries", JSONArray())
        }
    }

    private fun saveRoot(root: JSONObject) {
        val tmp = File(file.parentFile, "maya_memory.json.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    @Synchronized
    fun upsert(category: String, key: String, value: String) {
        val cleanCategory = category.trim().lowercase()
        val cleanKey = key.trim().lowercase()
        val root = loadRoot()
        val entries = root.getJSONArray("entries")
        val updated = JSONArray()
        var replaced = false

        for (i in 0 until entries.length()) {
            val item = entries.getJSONObject(i)
            val sameCat = item.optString("category").equals(cleanCategory, ignoreCase = true)
            val sameKey = item.optString("key").equals(cleanKey, ignoreCase = true)
            if (sameCat && sameKey) {
                updated.put(
                    JSONObject()
                        .put("category", cleanCategory)
                        .put("key", cleanKey)
                        .put("value", value.trim())
                        .put("updatedAt", System.currentTimeMillis())
                )
                replaced = true
            } else {
                updated.put(item)
            }
        }

        if (!replaced) {
            updated.put(
                JSONObject()
                    .put("category", cleanCategory)
                    .put("key", cleanKey)
                    .put("value", value.trim())
                    .put("updatedAt", System.currentTimeMillis())
            )
        }

        root.put("entries", updated)
        saveRoot(root)
    }

    @Synchronized
    fun get(category: String, key: String): String? {
        val cleanCategory = category.trim().lowercase()
        val cleanKey = key.trim().lowercase()
        val entries = loadRoot().getJSONArray("entries")
        for (i in 0 until entries.length()) {
            val item = entries.getJSONObject(i)
            if (item.optString("category").equals(cleanCategory, ignoreCase = true) &&
                item.optString("key").equals(cleanKey, ignoreCase = true)
            ) {
                return item.optString("value")
            }
        }
        return null
    }

    @Synchronized
    fun search(query: String, limit: Int = 8): List<MemoryEntry> {
        val q = query.trim().lowercase()
        val entries = loadRoot().getJSONArray("entries")
        val out = mutableListOf<MemoryEntry>()
        for (i in 0 until entries.length()) {
            val item = entries.getJSONObject(i)
            val cat = item.optString("category")
            val key = item.optString("key")
            val valStr = item.optString("value")
            if (q.isEmpty() || cat.lowercase().contains(q) || key.lowercase().contains(q) || valStr.lowercase().contains(q)) {
                out.add(
                    MemoryEntry(
                        category = cat,
                        key = key,
                        value = valStr,
                        updatedAt = item.optLong("updatedAt", 0L)
                    )
                )
            }
        }
        return out.sortedByDescending { it.updatedAt }.take(limit)
    }

    @Synchronized
    fun buildPromptContext(limit: Int = 10): String {
        val items = search("", limit)
        if (items.isEmpty()) return ""
        val lines = items.joinToString("\n") { "- [${it.category}] ${it.key}: ${it.value}" }
        return "Saved user memory:\n$lines"
    }
}
