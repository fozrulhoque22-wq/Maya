package com.maya.ai
import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object GeminiVoice {
  @Volatile var key = ""
  fun speak(ctx: Context, text: String): Boolean {
    if (key.isBlank() || text.isBlank()) return false
    return try {
      val part = JSONObject().put("type", "text").put("text", text)
      val input = JSONObject().put("type", "user_input").put("content", JSONArray().put(part))
      val voice = JSONObject().put("voice", "Achernar")
      val body = JSONObject().put("model", "gemini-3.8-flash-lite-tts")
        .put("input", JSONArray().put(input))
        .put("response_format", JSONObject().put("type", "audio"))
        .put("generation_config", JSONObject().put("speech_config", JSONArray().put(voice)))
      val c = URL("https://generativelanguage.googleapis.com/v1beta/interactions").openConnection() as HttpURLConnection
      c.requestMethod = "POST"
      c.connectTimeout = 5000
      c.readTimeout = 15000
      c.setRequestProperty("Content-Type", "application/json")
      c.setRequestProperty("x-goog-api-key", key)
      c.doOutput = true
      c.outputStream.use { it.write(body.toString().toByteArray()) }
      val res = c.inputStream.bufferedReader().readText()
      var data = ""
      val steps = JSONObject(res).getJSONArray("steps")
      for (i in 0 until steps.length()) {
        val parts = steps.getJSONObject(i).optJSONArray("content") ?: continue
        for (j in 0 until parts.length()) {
          val p = parts.getJSONObject(j)
          if (p.optString("type") == "audio") data = p.optString("data")
        }
      }
      if (data.isEmpty()) return false
      val f = File(ctx.cacheDir, "gemini.wav")
      f.writeBytes(Base64.decode(data, Base64.DEFAULT))
      if (!HumanVoice.playFile(f)) return false
      var n = 0
      while (HumanVoice.playing && n++ < 600) Thread.sleep(100)
      true
    } catch (_: Exception) { false }
  }
}
