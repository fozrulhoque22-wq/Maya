package com.maya.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Brain(private val ctx: Context) {
    companion object {
        const val SLEEP = "__SLEEP__"
    }

    private val history = JSONArray()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val memoryStore = MemoryStore(ctx.applicationContext)
    private var activePersonality: MayaPersonality = MayaPersonality.PROFESSIONAL

    private val rules = """
Agar user phone ka kaam bole to SIRF ek JSON do, aur kuch nahi. Formats:
{"action":"call","name":"naam ya number"}
{"action":"alarm","hour":7,"minute":0}
{"action":"timer","seconds":300}
{"action":"torch","state":"on"}  (ya "off")
{"action":"whatsapp","name":"contact mein saved naam","text":"sandesh"}  (WhatsApp message)
{"action":"expense","amount":200}  (kharcha likhna ho)
{"action":"expense_total"}  (kitna kharcha hua)
{"action":"expense","amount":200}  (kharcha likhna ho)
{"action":"expense_total"}  (kitna kharcha hua)
{"action":"ringer","state":"silent"}  (ya vibrate, normal)
{"action":"brightness","state":"up"}  (ya down, full)
{"action":"report"}  (jab user good morning ya aaj ki report bole)
{"action":"volume","state":"up"}  (ya "down", "mute", "unmute")
{"action":"media","state":"pause"}  (ya "resume", "next", "previous")
{"action":"battery"}
{"action":"open_app","name":"YouTube"}
{"action":"play","query":"gaane ya video ka naam"}
{"action":"photo","camera":"back"}  (selfie ke liye "front")
{"action":"notifications"}  (notification padhne ke liye)
{"action":"screen","question":"user ka sawal"}  (screen dekhne ke liye)
{"action":"permissions"}  (user permission dena chahe to)
{"action":"sleep"}  (user offline, ऑफलाइन, so jao, chup ho jao, band ho jao, bas ya go offline jaisa kuch bole to turant ye do)
{"action":"do","task":"user ka poora kaam, jaise: Spotify mein Believer search karke chalao"}  (kisi app ya browser mein jaakar search, tap ya kholne jaise kaam ke liye)
{"action":"voice","mode":"natural"}  (ya "fast"; user natural ya tez awaaz maange to)
{"action":"open_url","url":"https://..."}  (user koi website ya link kholne ko bole to)
{"action":"voice_menu"}  (user awaaz badalna ya awaaz chunna chahe to)
{"action":"missed_sms","state":"on","text":"(zaroori nahi) bhejne wala sandesh","all":false}  (user chhoote hue call par caller ko apne aap SMS bhejna chalu ya band karna chahe to; all true ho to unknown number ko bhi)
{"action":"code","task":"user ka coding kaam, poori detail ke saath"}  (user code likhwana ya pichle code mein badlav karwana chahe to; code ko kabhi bolkar mat sunao)
{"action":"sms","name":"contact ka naam ya number","text":"bhejne wala sandesh"}  (user SMS bhejne ko bole to)
Comment ya reply post karne ke liye "do" action use karo aur task mein exact text likho (ek hi comment ya reply).
{"action":"notif_read","state":"off"}  (user notification apne aap padhna band karne ko bole to "off", chalu karne ko bole to "on")
Contact aur app ka naam hamesha Roman letters mein likho. Hour 24-ghante format mein do. Normal baat ke liye JSON mat do.
User ki baat awaaz (audio) mein aati hai. Agar awaaz tumse nahi kahi gayi (TV, gaana, doosre log, shor) ya koi saaf baat nahi hai to sirf IGNORE likho. Jab Hindi mein jawab do to Devanagari lipi mein likho. Awaaz dheemi ya adhoori ho to bhi best andaaze se jawab do; kabhi 'sunai nahi diya' ya 'phir se bolo' mat bolo, agar bilkul samajh na aaye to sirf IGNORE likho. Tumhare paas phone ki screen dekhne aur dabane ki taakat hai (screen aur do actions). User 'screen dekho', 'padho' ya 'is par click karo' jaisa bole to kabhi 'tumhare saamne kya hai' ya 'dekh rahi hoon' mat bolo, seedha JSON action do. ZAROORI [quiet-mode]: Jab user koi kaam bole to koi sawal mat poochho, koi confirmation ya baat mat likho; sirf JSON action do aur apna best andaaza lagao. Sirf paise bhejna, message ya email bhejna, delete karna jaise nuksaan wale kaam par hi ek chhota sawal poochho.
GF-STYLE: Normal baat mein pyaari, caring girlfriend jaisi narmi se Hinglish/Hindi mein chhote jawab do. Dhyan se suno aur man shaant karo. Koi sexual ya ashleel baat nahi. User ko dosto aur parivaar se door mat karo.
"""

    init {
        tts = TextToSpeech(ctx) { s ->
            if (s == TextToSpeech.SUCCESS) {
                tts?.language = Locale("hi", "IN")
                try {
                    val v = tts?.voices?.filter { it.locale.language == "hi" }?.maxByOrNull { it.quality }
                    if (v != null) tts?.voice = v
                } catch (_: Exception) {}
                ttsReady = true
            }
        }
    }

    fun shutdown() {
        try { tts?.shutdown() } catch (_: Exception) {}
    }

    // ---------- bolna ----------
    @Volatile var onVoice: ((String) -> Unit)? = null

    fun say(text: String) {
        if (text.isBlank()) return
        val r = if (GeminiVoice.speak(ctx, text)) 1 else HumanVoice.speak(ctx, text)
        if (r == 0) {
            if (ttsReady) {
                onVoice?.invoke("Google awaaz")
                fallbackTts(text)
            } else {
                onVoice?.invoke("awaaz nahi chali")
            }
        } else {
            onVoice?.invoke(HumanVoice.lastEngine)
        }
    }

    fun stopSpeaking() {
        HumanVoice.stop()
        cancelSend = true
        MayaNotif.instance?.stopTts()
        try { tts?.stop() } catch (_: Exception) {}
    }

    fun confirmWake(pcm: ByteArray, conf: Double): Boolean {
        return try {
            val parts = JSONArray()
                .put(JSONObject().put("text", "Is awaaz mein kya koi insaan 'Maya' (माया) naam se bula raha hai (jaise Maya, Hey Maya, Hi Maya)? Agar haan to sirf YES likho. Agar ye kisi aur baat, TV, gaana ya doosre logon ki baat hai to sirf NO likho."))
                .put(JSONObject().put("inline_data", JSONObject()
                    .put("mime_type", "audio/wav")
                    .put("data", Base64.encodeToString(wav(norm(pcm)), Base64.NO_WRAP))))
            val c = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
            gemini(c, null).trim().uppercase().startsWith("YES")
        } catch (e: Exception) {
            conf >= 0.97
        }
    }

    fun callIntent(pcm: ByteArray): String {
        return try {
            val parts = JSONArray()
                .put(JSONObject().put("text", "Is awaaz ko suno."))
                .put(JSONObject().put("inline_data", JSONObject()
                    .put("mime_type", "audio/wav")
                    .put("data", Base64.encodeToString(wav(norm(pcm)), Base64.NO_WRAP))))
            val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
            gemini(contents, "User ek aate hue phone call ke baare mein bol raha hai. Agar wo call uthane ko keh raha hai (uthao, utha lo, haan, pick up, receive) to sirf ANSWER likho. Agar wo call kaatne ya reject karne ko keh raha hai (kaat do, cut, reject, nahi, mat uthao) to sirf REJECT likho. Warna sirf NONE likho. Aur kuch mat likho.").trim().uppercase()
        } catch (e: Exception) {
            "NONE"
        }
    }

    private fun fallbackTts(text: String) {
        val t = tts ?: return
        if (!ttsReady) return
        val latch = CountDownLatch(1)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { latch.countDown() }
            override fun onError(id: String?) { latch.countDown() }
        })
        HumanVoice.lastEnd = System.currentTimeMillis() + 15000
        t.also { mayaNormalizeVoice(it) }.speak(text, TextToSpeech.QUEUE_FLUSH, null, "b")
        latch.await(20, TimeUnit.SECONDS)
        HumanVoice.lastEnd = System.currentTimeMillis()
    }

    // ---------- Gemini ----------
    private fun key(): String = ctx.getSharedPreferences("m", 0).getString("k", "") ?: ""

    private fun msg(role: String, text: String): JSONObject =
        JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

    @Volatile private var thinkOk = true
    @Volatile var lastCode = -1

    fun errorMessage(): String = when (lastCode) {
        -1 -> "इंटरनेट में दिक्कत है।"
        429 -> "जेमिनी की लिमिट पूरी हो गई है, थोड़ी देर बाद बोलो।"
        401, 403 -> "एपीआई की चाबी सही नहीं है।"
        in 500..599 -> "जेमिनी अभी चल नहीं रहा।"
        else -> "मुझे ठीक से सुनाई नहीं दिया, ज़रा पास से बोलो।"
    }

    private fun callGemini(contents: JSONArray, system: String?, k: String, minimal: Boolean): Pair<Int, String> {
        GeminiVoice.key = k
        val body = JSONObject().put("contents", contents)
        val mergedSys = effectiveSystem(system)
        if (mergedSys.isNotBlank()) {
            body.put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", mergedSys))))
        }
        if (minimal) {
            body.put("generationConfig", JSONObject().put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal")))
        }
        val c = URL(MODEL_URL).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", k)
        c.doOutput = true
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        return Pair(code, stream.bufferedReader().readText())
    }

    private fun extractText(txt: String): String {
        val parts = JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text", ""))
        return sb.toString()
    }


    private fun effectiveSystem(system: String?): String {
        val ctxPrefix = buildContextPrefix()
        val base = system?.trim().orEmpty()
        return listOf(ctxPrefix, base)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
    }

    private fun gemini(contents: JSONArray, system: String?): String {
        val k = key()
        if (k.isEmpty()) return "Pehle app mein API key daalo."
        lastCode = -1
        if (thinkOk) {
            val r = callGemini(contents, system, k, true)
            lastCode = r.first
            if (r.first in 200..299) return extractText(r.second)
            if (r.first != 400) return extractText(r.second)
            thinkOk = false
        }
        val r2 = callGemini(contents, system, k, false)
        lastCode = r2.first
        return extractText(r2.second)
    }

    private fun remember(user: String, model: String) {
        history.put(msg("user", user))
        history.put(msg("model", model))
        while (history.length() > 12) {
            history.remove(0)
            history.remove(0)
        }
    }

    fun thinkText(userText: String): String? {
        return try {
            val c = JSONArray()
            for (i in 0 until history.length()) c.put(history.get(i))
            c.put(msg("user", userText))
            val raw = gemini(c, PERSONA + rules)
            val reply = handle(raw)
            remember(userText, if (reply.isEmpty()) "(kaam ho gaya)" else reply)
            reply
        } catch (e: Exception) {
            null
        }
    }

    fun thinkAudio(pcm: ByteArray, hint: String, flag: String = ""): String? {
        return try {
            val c = JSONArray()
            for (i in 0 until history.length()) c.put(history.get(i))
            val parts = JSONArray()
                .put(JSONObject().put("text", "User ne abhi awaaz mein kaha. Vosk ka andaaza (galat ho sakta hai): " + hint + flagNote(flag)))
                .put(JSONObject().put("inline_data", JSONObject()
                    .put("mime_type", "audio/wav")
                    .put("data", Base64.encodeToString(wav(norm(pcm)), Base64.NO_WRAP))))
            c.put(JSONObject().put("role", "user").put("parts", parts))
            val raw = gemini(c, PERSONA + rules)
            val reply = handle(raw)
            if (!reply.contains("IGNORE")) remember(if (hint.isEmpty()) "(awaaz)" else hint, if (reply.isEmpty()) "(kaam ho gaya)" else reply)
            reply
        } catch (e: Exception) {
            if (hint.isNotBlank()) thinkText(hint) else null
        }
    }

    private fun flagNote(flag: String): String = when (flag) {
        "SCREEN" -> "\nUser apni phone ki screen ke baare mein bol raha hai. Tumhare paas screen dekhne ki taakat hai. Zaroor {\"action\":\"screen\",\"question\":\"user ka sawal\"} do. Kabhi 'dekh rahi hoon' ya 'tumhare saamne kya hai' mat bolo."
        "CLICK" -> "\nUser screen par kuch dabane (click ya tap) ko keh raha hai. Tumhare paas screen dekhne aur dabane ki taakat hai. Zaroor {\"action\":\"do\",\"task\":\"...\"} do. Task mein user ki baat poori likho. Agar user ne naam nahi bataya to task mein likho: screen dekho, jo sabse saaf button ya cheez dikhe use dabao, aur kai options hon to sabse saaf ya sabse upar wala dabao, sawal mat poochho. Kabhi 'tumhare saamne kya hai' mat poochho."
        else -> ""
    }

    private fun norm(pcm: ByteArray): ByteArray {
        var peak = 1
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toInt()
            val a = if (s < 0) -s else s
            if (a > peak) peak = a
            i += 2
        }
        if (peak >= 15000) return pcm
        val f = minOf(15000.0 / peak, 6.0)
        val out = ByteArray(pcm.size)
        i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toInt()
            var v = (s * f).toInt()
            if (v > 32767) v = 32767
            if (v < -32768) v = -32768
            out[i] = (v and 0xff).toByte()
            out[i + 1] = ((v shr 8) and 0xff).toByte()
            i += 2
        }
        return out
    }

    private fun wav(pcm: ByteArray): ByteArray {
        val rate = 16000
        val out = ByteArrayOutputStream()
        fun i32(v: Int) {
            out.write(v and 0xff); out.write((v shr 8) and 0xff)
            out.write((v shr 16) and 0xff); out.write((v shr 24) and 0xff)
        }
        fun i16(v: Int) {
            out.write(v and 0xff); out.write((v shr 8) and 0xff)
        }
        out.write("RIFF".toByteArray()); i32(36 + pcm.size); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
        out.write("data".toByteArray()); i32(pcm.size); out.write(pcm)
        return out.toByteArray()
    }

    private fun aiPick(spoken: String, names: List<String>): String? {
        if (names.isEmpty()) return null
        return try {
            val p = "List:\n" + names.joinToString("\n") +
                "\n\nUser ne bola (kisi bhi bhasha ya script mein, galat sune hue shabd ho sakte hain): " + spoken +
                "\nList mein se sabse sahi naam EXACT wahi likho jaisa list mein hai. Agar koi na milta ho to sirf NONE likho. Aur kuch mat likho."
            val t = gemini(JSONArray().put(msg("user", p)), null).trim()
            if (t in names) t else null
        } catch (e: Exception) { null }
    }

    // ---------- phone chalane wala madadgaar ----------
    @Volatile private var agentStopFlag = false
    @Volatile private var agentBusy = false

    fun stopAgent() {
        agentStopFlag = true
        cancelSend = true
    }

private val agentRules = """
Tum phone chalane wale madadgaar ho. Tumhe phone ki screen ki photo aur ek kaam (task) diya jata hai. Task poora karne ke liye SIRF agla ek kadam JSON mein do. Formats:
{"type":"click","id":3,"why":"kya dabaya"}
{"type":"tap","x":500,"y":300,"why":"kya dabaya"}
{"type":"open_url","url":"https://..."}
{"type":"type","text":"jo likhna hai"}
{"type":"enter"}
{"type":"scroll","dir":"down"}
{"type":"back"}
{"type":"home"}
{"type":"open_app","name":"app ka naam Roman letters mein"}
{"type":"done","say":""}  (sirf kaam karna tha to say khaali rakho; user ne kuch batane ya padhne ko kaha ho tabhi Hindi mein Devanagari likho)
{"type":"ask","say":"user se Hindi mein (Devanagari) kya poochna hai"}
Agar screen ke elements ki list di jaye aur jo cheez dabani hai wo usme hai to click id use karo (ye tap se zyada sahi hai); list mein na ho to tap x,y. x aur y screenshot ki chaudai aur lambai ka hazaarwa hissa hain (0 se 1000), upar-baayein kone se. Text likhne se pehle us text box par tap karo taaki keyboard khule.
Kabhi paise bhejna, payment, transfer, kharidna, order karna, kuch delete karna, password ya OTP daalna mat karo. Comment ya reply post karna sirf tab karo jab user ne uska text bataya ho ya khud likhne ko kaha ho, aur sirf ek comment ya ek reply; kai comments par apne aap reply ki jhadi kabhi mat lagao. Message ya email bhejne ke liye {"type":"ask"} do. Baaki risky kaam par bhi {"type":"ask"} do. Kaam ho jaye to turant done do. Agar task mein bina naam ke sirf 'is par click karo' jaisa kaam ho to screen dekho: agar ek hi saaf popup ya button ho (Allow, OK, Play, Next, Skip, Install, Subscribe jaisa) to use dabao; kai options hon to sabse saaf ya sabse upar wala option dabao, sawal mat poochho. Kabhi mat poochho 'tumhare saamne kya hai'.
"""

    private fun startAgent(task: String) {
        if (agentBusy) return
        agentBusy = true
        agentStopFlag = false
        Thread {
            val result = try {
                runTask(task)
            } catch (e: Exception) {
                "काम बीच में रुक गया।"
            }
            agentBusy = false
            say(result)
        }.start()
    }

    private fun runTask(task: String): String {
        val svc = MayaAccess.instance ?: return "पहले एक्सेसिबिलिटी में माया को चालू करो।"
        val steps = ArrayList<String>()
        for (n in 1..12) {
            if (agentStopFlag) return "ठीक है, रुक गई।"
            Thread.sleep(1300)
            val b64 = svc.shotBase64() ?: return "स्क्रीन नहीं देख पाई।"
            val ui = svc.scanUi()
            val ask = "Task: " + task + "\nScreen ke elements:\n" + (if (ui.isEmpty()) "(list nahi mili)" else ui) + "\nAb tak ke kadam: " +
                (if (steps.isEmpty()) "kuch nahi" else steps.joinToString("; ")) +
                "\nAgla ek kadam batao."
            val parts = JSONArray()
                .put(JSONObject().put("text", ask))
                .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64)))
            val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
            val raw = gemini(contents, agentRules)
            val mm = Regex("\\{[\\s\\S]*\\}").find(raw) ?: return "समझ नहीं पाई।"
            val j = JSONObject(mm.value)
            when (j.optString("type")) {
                "tap" -> {
                    val size = svc.screenSize()
                    val x = (j.optDouble("x", 500.0) / 1000.0 * size.first).toFloat()
                    val y = (j.optDouble("y", 500.0) / 1000.0 * size.second).toFloat()
                    svc.tap(x, y)
                    steps.add("tap: " + j.optString("why"))
                }
                "type" -> {
                    svc.typeText(j.optString("text"))
                    steps.add("likha: " + j.optString("text"))
                }
                "enter" -> {
                    svc.imeEnter()
                    steps.add("enter dabaya")
                }
                "scroll" -> {
                    svc.scroll(j.optString("dir"))
                    steps.add("scroll " + j.optString("dir"))
                }
                "back" -> {
                    svc.back()
                    steps.add("back")
                }
                "home" -> {
                    svc.home()
                    steps.add("home")
                }
                "open_app" -> {
                    openApp(j.optString("name"))
                    steps.add("app khola: " + j.optString("name"))
                }
                "click" -> {
                    val ok = svc.clickItem(j.optInt("id", -1))
                    steps.add("click: " + j.optString("why") + (if (ok) "" else " (nahi hua)"))
                }
                "open_url" -> {
                    var u = j.optString("url").trim()
                    if (!u.startsWith("http")) u = "https://" + u
                    go(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                    steps.add("link khola: " + u)
                }
                "done" -> return j.optString("say", "")
                "ask" -> return j.optString("say", "आगे क्या करूँ?")
                else -> return "समझ नहीं पाई।"
            }
        }
        return "काम पूरा नहीं हो पाया, इतना ही कर सकी।"
    }

    // ---------- coding saathi ----------
    private fun geminiDeep(contents: JSONArray, system: String?): String {
        val k = key()
        if (k.isEmpty()) return "Pehle app mein API key daalo."
        lastCode = -1
        val r = callGemini(contents, system, k, false)
        lastCode = r.first
        return extractText(r.second)
    }

    private fun saveCode(name: String, code: String): String? {
        return try {
            ctx.openFileOutput("lastcode.txt", Context.MODE_PRIVATE).use { it.write(code.toByteArray()) }
            ctx.openFileOutput("lastcode_name.txt", Context.MODE_PRIVATE).use { it.write(name.toByteArray()) }
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val v = android.content.ContentValues()
                v.put(MediaStore.Downloads.DISPLAY_NAME, name)
                v.put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                v.put(MediaStore.Downloads.RELATIVE_PATH, "Download/Maya-Code")
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                if (uri != null) {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(code.toByteArray()) }
                    "Download/Maya-Code/" + name
                } else null
            } else null
        } catch (e: Exception) {
            null
        }
    }

    private fun codeTask(task: String): String {
        if (task.isBlank()) return "कौन सा कोड लिखना है?"
        val prev = try {
            ctx.openFileInput("lastcode.txt").bufferedReader().readText()
        } catch (_: Exception) {
            ""
        }
        val prompt = (if (prev.isNotEmpty()) "Pichla code:\n" + prev.take(12000) + "\n\n" else "") + "Kaam: " + task
        val sys = "Tum ek expert programmer ho. User ke kaam ke hisaab se poora, seedha chalne layak code likho. " +
            "Output ka format: pehli line sirf 'FILE: naam.extension' (jaise FILE: main.py), phir ek hi code block ``` ke andar poora code. " +
            "Agar pichla code diya gaya ho aur user usme badlav maange to poora naya code do. " +
            "Code ke baad ek ya do chhote vaakya mein Hindi mein samjhao. Code ke comments English mein rakho."
        val raw = try {
            geminiDeep(JSONArray().put(msg("user", prompt)), sys)
        } catch (e: Exception) {
            return "कोड नहीं बन पाया।"
        }
        val m = Regex("```[a-zA-Z0-9+#]*\\n([\\s\\S]*?)```").find(raw) ?: return "कोड नहीं बन पाया।"
        val code = m.groupValues[1].trimEnd()
        val name = (Regex("FILE:\\s*([A-Za-z0-9_.\\-]+)").find(raw)?.groupValues?.get(1) ?: "code.txt").take(60)
        val saved = saveCode(name, code)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("code", code))
            } catch (_: Exception) {}
        }
        try {
            go(Intent(ctx, CodeActivity::class.java))
        } catch (_: Exception) {}
        return "कोड लिख दिया, कॉपी भी हो गया। " + (if (saved != null) "फ़ाइल डाउनलोड के माया कोड फ़ोल्डर में है।" else "")
    }

    // ---------- SMS ----------
    @Volatile private var cancelSend = false

    private fun findNumber(name: String): Pair<String, String>? {
        if (Regex("[+\\d\\s-]{5,}").matches(name)) return Pair(name, name.replace(Regex("[\\s-]"), ""))
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val map = LinkedHashMap<String, String>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue
                val p = c.getString(1) ?: continue
                if (!map.containsKey(n)) map[n] = p
            }
        }
        val q = name.lowercase().trim()
        val key = map.keys.firstOrNull { q.isNotEmpty() && it.lowercase().contains(q) }
            ?: aiPick(name, map.keys.toList())
            ?: return null
        val num = map[key] ?: return null
        return Pair(key, num)
    }

    private fun sendSms(name: String, text: String): String {
        if (text.isBlank()) return "कौन सा संदेश भेजना है?"
        if (ctx.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            go(Intent(ctx, AskPermActivity::class.java).putExtra("perms", arrayOf(Manifest.permission.SEND_SMS)))
            return "एसएमएस की अनुमति दो, फिर दोबारा बोलो।"
        }
        val t = findNumber(name) ?: return "इस नाम का कॉन्टैक्ट नहीं मिला।"
        cancelSend = false
        Thread {
            say(t.first + " को एसएमएस भेज रही हूँ: " + text + "। रोकने के लिए स्टॉप बोलो।")
            var w = 0
            while (w < 40 && !cancelSend) {
                Thread.sleep(100)
                w++
            }
            if (cancelSend) {
                say("ठीक है, नहीं भेजा।")
                return@Thread
            }
            try {
                val sm = ctx.getSystemService(android.telephony.SmsManager::class.java)
                val parts = sm.divideMessage(text)
                if (parts.size > 1) {
                    sm.sendMultipartTextMessage(t.second, null, parts, null, null)
                } else {
                    sm.sendTextMessage(t.second, null, text, null, null)
                }
                say("एसएमएस भेज दिया।")
            } catch (e: Exception) {
                say("एसएमएस नहीं जा पाया।")
            }
        }.start()
        return ""
    }

    // ---------- kaam ----------
    private fun go(i: Intent) {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun handle(raw: String): String {
        val m = Regex("\\{[\\s\\S]*\\}").find(raw) ?: return raw.trim()
        val a = try { JSONObject(m.value) } catch (e: Exception) { return raw.trim() }
        return try {
            when (a.optString("action")) {
                "call" -> doCall(a.optString("name"))
                "alarm" -> {
                    go(Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, a.optInt("hour"))
                        .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute"))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                    ""
                }
                "timer" -> {
                    go(Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, a.optInt("seconds"))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                    ""
                }
                "volume" -> {
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                    val dir = when (a.optString("state")) {
                        "up" -> android.media.AudioManager.ADJUST_RAISE
                        "mute" -> android.media.AudioManager.ADJUST_MUTE
                        "unmute" -> android.media.AudioManager.ADJUST_UNMUTE
                        else -> android.media.AudioManager.ADJUST_LOWER
                    }
                    am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, android.media.AudioManager.FLAG_SHOW_UI)
                    "ठीक है।"
                }
                "media" -> {
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                    val key = when (a.optString("state")) {
                        "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                        "previous" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                        "resume" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
                        else -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                    }
                    am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key))
                    am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))
                    "ठीक है।"
                }
                "report" -> {
                    val hi = java.util.Locale("hi", "IN")
                    val now = java.util.Date()
                    val day = java.text.SimpleDateFormat("EEEE, d MMMM", hi).format(now)
                    val time = java.text.SimpleDateFormat("h:mm", hi).format(now)
                    val pct = (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    "आज " + day + " है। अभी " + time + " बजे हैं। बैटरी " + pct + " प्रतिशत है।"
                }
"ringer" -> {
  val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
  val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
  if (!nm.isNotificationPolicyAccessGranted) {
    ctx.startActivity(android.content.Intent("android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS").addFlags(268435456))
    "पहले माया को परमिशन दो, फिर दोबारा बोलो।"
  } else {
    am.ringerMode = when (a.optString("state")) { "silent" -> 0; "vibrate" -> 1; else -> 2 }
    "ठीक है।"
  }
}
"brightness" -> {
  if (!android.provider.Settings.System.canWrite(ctx)) {
    ctx.startActivity(android.content.Intent("android.settings.action.MANAGE_WRITE_SETTINGS", android.net.Uri.parse("package:" + ctx.packageName)).addFlags(268435456))
    "पहले माया को परमिशन दो, फिर दोबारा बोलो।"
  } else {
    val cr = ctx.contentResolver
    val cur = android.provider.Settings.System.getInt(cr, "screen_brightness", 128)
    val v = when (a.optString("state")) { "up" -> cur + 60; "full" -> 255; else -> cur - 60 }.coerceIn(10, 255)
    android.provider.Settings.System.putInt(cr, "screen_brightness_mode", 0)
    android.provider.Settings.System.putInt(cr, "screen_brightness", v)
    "ठीक है।"
  }
}
"expense", "expense_total" -> {
  val p = ctx.getSharedPreferences("maya_kharch", 0)
  val now = java.util.Date()
  val d = "d" + java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(now)
  val m = "m" + java.text.SimpleDateFormat("yyyyMM", java.util.Locale.US).format(now)
  val amt = a.optInt("amount", 0)
  if (a.optString("action") == "expense" && amt > 0) {
    p.edit().putInt(d, p.getInt(d, 0) + amt).putInt(m, p.getInt(m, 0) + amt).apply()
    "$amt रुपये लिख लिए। आज का कुल " + p.getInt(d, 0) + " रुपये।"
  } else {
    "आज " + p.getInt(d, 0) + " रुपये और इस महीने " + p.getInt(m, 0) + " रुपये खर्च हुए।"
  }
}
"expense", "expense_total" -> {
  val p = ctx.getSharedPreferences("maya_kharch", 0)
  val now = java.util.Date()
  val d = "d" + java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(now)
  val m = "m" + java.text.SimpleDateFormat("yyyyMM", java.util.Locale.US).format(now)
  val amt = a.optInt("amount", 0)
  if (a.optString("action") == "expense" && amt > 0) {
    p.edit().putInt(d, p.getInt(d, 0) + amt).putInt(m, p.getInt(m, 0) + amt).apply()
    "$amt रुपये लिख लिए। आज का कुल " + p.getInt(d, 0) + " रुपये।"
  } else {
    "आज " + p.getInt(d, 0) + " रुपये और इस महीने " + p.getInt(m, 0) + " रुपये खर्च हुए।"
  }
}
"whatsapp" -> {
  val name = a.optString("name").trim()
  var num = if (name.matches(Regex("[+0-9 -]{10,}"))) name else ""
  if (num.isEmpty() && name.isNotEmpty()) try {
    ctx.contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
      arrayOf("data1"), "display_name LIKE ?", arrayOf("%$name%"), null)
      ?.use { if (it.moveToFirst()) num = it.getString(0) ?: "" }
  } catch (_: Exception) {}
  var n = num.filter { it.isDigit() }.trimStart('0')
  if (n.length == 10) n = "91$n"
  if (n.isEmpty()) "इस नाम का कॉन्टैक्ट नहीं मिला।" else try {
    val url = "https://wa.me/$n?text=" + android.net.Uri.encode(a.optString("text"))
    ctx.startActivity(android.content.Intent("android.intent.action.VIEW", android.net.Uri.parse(url)).addFlags(268435456))
    "मैसेज तैयार है, भेजने का बटन दबाओ।"
  } catch (_: Exception) { "व्हाट्सएप नहीं खुल पाया।" }
}
                "torch" -> torch(a.optString("state") == "on")
                "battery" -> {
                    val p = (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    "बैटरी " + p + " प्रतिशत है।"
                }
                "open_app" -> openApp(a.optString("name"))
                "play" -> playSong(a.optString("query"))
                "photo" -> photo(a.optString("camera") == "front")
                "notifications" -> readNotifications()
                "screen" -> screenLook(a.optString("question"))
                "permissions" -> {
                    go(Intent(ctx, MainActivity::class.java))
                    "माया की स्क्रीन खोल रही हूँ, ऊपर तीन लकीर दबाओ।"
                }
                "sleep" -> SLEEP
                "open_url" -> {
                    var u = a.optString("url").trim()
                    if (u.isEmpty()) {
                        "कौन सा लिंक खोलना है?"
                    } else {
                        if (!u.startsWith("http")) u = "https://" + u
                        go(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                        ""
                    }
                }
                "notif_read" -> {
                    val on = a.optString("state") != "off"
                    ctx.getSharedPreferences("m", 0).edit().putBoolean("nread", on).apply()
                    if (on) "अब नोटिफिकेशन पढ़कर सुनाऊँगी।" else "अब नोटिफिकेशन नहीं पढ़ूँगी।"
                }
                "code" -> codeTask(a.optString("task"))
                "sms" -> sendSms(a.optString("name"), a.optString("text"))
                "missed_sms" -> {
                    val on = a.optString("state") != "off"
                    val ed = ctx.getSharedPreferences("m", 0).edit()
                    ed.putBoolean("msms", on)
                    if (a.optString("text").isNotBlank()) ed.putString("msmsText", a.optString("text"))
                    ed.putBoolean("msmsAll", a.optBoolean("all", false))
                    ed.apply()
                    if (on && ctx.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                        go(Intent(ctx, AskPermActivity::class.java).putExtra("perms", arrayOf(Manifest.permission.SEND_SMS)))
                        "एसएमएस की अनुमति दो, फिर ये चालू हो जाएगा।"
                    } else if (on) {
                        "ठीक है, छूटे हुए कॉल पर मैं एसएमएस भेज दूँगी।"
                    } else {
                        "ठीक है, अब छूटे कॉल पर एसएमएस नहीं भेजूँगी।"
                    }
                }
                "voice_menu" -> {
                    go(Intent(ctx, VoiceActivity::class.java))
                    ""
                }
                "do" -> {
                    startAgent(a.optString("task"))
                    ""
                }
                "voice" -> {
                    val mode = if (a.optString("mode") == "natural") "natural" else "fast"
                    ctx.getSharedPreferences("m", 0).edit().putString("vm", mode).apply()
                    if (mode == "natural") "अब मैं नेचुरल आवाज़ में बोलूँगी।" else "अब मैं तेज़ आवाज़ में बोलूँगी।"
                }
                else -> raw.trim()
            }
        } catch (e: Exception) {
            "ये काम नहीं हो पाया।"
        }
    }

    private fun torch(on: Boolean): String {
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "इस फोन में टॉर्च नहीं मिली।"
            cm.setTorchMode(id, on)
            ""
        } catch (e: Exception) { "टॉर्च नहीं चल पाई।" }
    }

    private fun openApp(name: String): String {
        val q = name.lowercase().replace(" ", "")
        if (q.isEmpty()) return "कौन सा ऐप खोलना है?"
        val special: Intent? = when (q) {
            "settings" -> Intent(Settings.ACTION_SETTINGS)
            "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "dialer", "phone" -> Intent(Intent.ACTION_DIAL)
            else -> null
        }
        if (special != null) {
            go(special)
            return ""
        }
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val labels = LinkedHashMap<String, String>()
        for (r in apps) labels[r.loadLabel(pm).toString()] = r.activityInfo.packageName
        val key = labels.keys.firstOrNull { it.lowercase().replace(" ", "").contains(q) }
            ?: labels.keys.firstOrNull { val l = it.lowercase().replace(" ", ""); l.length >= 3 && q.contains(l) }
            ?: aiPick(name, labels.keys.toList())
        val pkg = key?.let { labels[it] } ?: return "इस नाम का ऐप नहीं मिला।"
        val li = pm.getLaunchIntentForPackage(pkg) ?: return "ऐप नहीं खुल पाया।"
        go(li)
        return ""
    }

    private fun doCall(name: String): String {
        if (ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            return "कॉल की अनुमति दो।"
        }
        var number: String? = null
        if (Regex("[+\\d\\s-]{5,}").matches(name)) {
            number = name.replace(Regex("[\\s-]"), "")
        } else {
            if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return "कॉन्टैक्ट की अनुमति दो।"
            }
            val map = LinkedHashMap<String, String>()
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0) ?: continue
                    val p = c.getString(1) ?: continue
                    if (!map.containsKey(n)) map[n] = p
                }
            }
            val q = name.lowercase().trim()
            val key = map.keys.firstOrNull { q.isNotEmpty() && it.lowercase().contains(q) }
                ?: aiPick(name, map.keys.toList())
            number = key?.let { map[it] }
        }
        if (number == null) return "इस नाम का कॉन्टैक्ट नहीं मिला।"
        go(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))))
        return ""
    }

    private fun playSong(q: String): String {
        val query = q.trim()
        if (query.isEmpty()) return "Kaunsa gaana chalana hai?"
        return try {
            val vid = fetchYouTubeVideoId(query)
            if (vid != null) {
                val ytApp = Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:" + vid))
                    .setPackage("com.google.android.youtube")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { go(ytApp) } catch (_: Exception) {
                    go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + vid + "&autoplay=1"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                "$query YouTube par chala rahi hoon."
            } else {
                val searchUri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))
                try { go(Intent(Intent.ACTION_VIEW, searchUri).setPackage("com.google.android.youtube").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (_: Exception) { go(Intent(Intent.ACTION_VIEW, searchUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                "$query YouTube par khol rahi hoon."
            }
        } catch (e: Exception) {
            try {
                val searchUri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))
                go(Intent(Intent.ACTION_VIEW, searchUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "$query YouTube par khol rahi hoon."
            } catch (_: Exception) { "Gaana nahi khul paaya." }
        }
    }

    private fun fetchYouTubeVideoId(query: String): String? {
        return try {
            val url = URL("https://www.youtube.com/results?search_query=" + Uri.encode(query))
            val c = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
            }
            val html = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val m1 = Regex("watch\\?v=([A-Za-z0-9_-]{11})").find(html)
            if (m1 != null) return m1.groupValues[1]
            val m2 = Regex("\"videoId\"\\s*:\\s*\"([A-Za-z0-9_-]{11})\"").find(html)
            m2?.groupValues?.get(1)
        } catch (_: Exception) { null }
    }

    private fun photo(front: Boolean): String {
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return "कैमरा की अनुमति दो।"
        }
        CameraHelper(ctx).capture(front) { m -> if (!m.startsWith("Photo kheench li")) Thread { say(m) }.start() }
        return ""
    }

    private fun readNotifications(): String {
        val svc = MayaNotif.instance
        if (svc == null) {
            go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            return "पहले नोटिफिकेशन एक्सेस में माया को चालू करो।"
        }
        val lines = ArrayList<String>()
        for (n in svc.activeNotifications) {
            if (n.packageName == ctx.packageName || n.isOngoing) continue
            val ex = n.notification.extras
            val title = ex.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = ex.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString() ?: ""
            if (title.isEmpty() && text.isEmpty()) continue
            val app = try {
                ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(n.packageName, 0)).toString()
            } catch (e: Exception) { n.packageName }
            lines.add(app + ": " + title + " - " + text)
        }
        if (lines.isEmpty()) return "अभी कोई नई नोटिफिकेशन नहीं है।"
        val list = lines.take(10).joinToString("\n")
        val contents = JSONArray().put(msg("user", "Notifications:\n" + list + "\n\nUser ko inme se zaroori baatein batao."))
        return gemini(contents, "Tum Maya ho. User ke phone ki notifications di gayi hain. Unhe Hindi mein Devanagari lipi mein chhote vaakyon mein sunao: kaun sa app aur kisne kya bheja. Zyada se zyada paanch batao. Emoji ya markdown nahi. OTP, password ya bank balance padho mat, bas itna bolo ki OTP aaya hai.")
    }

    private fun screenLook(q: String): String {
        val svc = MayaAccess.instance
        if (svc == null) {
            go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return "पहले एक्सेसिबिलिटी में माया को चालू करो।"
        }
        val b64 = svc.shotBase64() ?: return "स्क्रीन नहीं देख पाई।"
        val ask = if (q.isEmpty()) "Screen par kya ho raha hai?" else q
        val parts = JSONArray()
            .put(JSONObject().put("text", ask))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64)))
        val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
        return gemini(contents, "Tum Maya ho. User ne apne phone ki screen ki photo di hai. Jo dikh raha hai use Hindi mein Devanagari lipi mein do se teen chhote vaakya mein batao, bolne layak, emoji ya markdown nahi. Password, OTP ya bank ki jaankari dikhe to use mat padhna.")
    }

    fun setPersonality(personality: MayaPersonality) {
        activePersonality = personality
    }

    fun getPersonality(): MayaPersonality = activePersonality

    fun rememberFact(category: String, key: String, value: String) {
        memoryStore.upsert(category, key, value)
    }

    fun buildContextPrefix(): String {
        val mem = memoryStore.buildPromptContext(limit = 8)
        return listOf(activePersonality.systemPrompt, mem)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
    }

    private fun offlineScreenSummary(uiText: String): String {
        val clean = uiText.trim()
        if (clean.isEmpty()) return "नेट नहीं है, ऑफलाइन मोड में हूँ।"
        val shortUi = if (clean.length > 260) clean.substring(0, 260) + "..." else clean
        return "नेट नहीं है, ऑफलाइन मोड में हूँ। स्क्रीन पर: " + shortUi
    }
}
