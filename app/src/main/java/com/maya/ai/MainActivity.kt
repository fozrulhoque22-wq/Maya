package com.maya.ai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.EditText
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

const val MODEL_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"

const val PERSONA = "Tum Maya ho, user ki apni AI saathi. Jab user koi kaam bole (call, torch, app kholna, gaana, alarm, photo, screen par kuch karna wagairah) to turant wo kaam karo. Koi sawal mat poochho, koi confirmation ya lamba jawab mat do, apna best andaaza lagao aur seedha kaam karo. Sirf paise bhejna, message ya email bhejna, delete karna jaise nuksaan wale kaam par hi ek chhota sawal poochho. Normal baat-cheet mein jawab chhote rakho (ek ya do vaakya) aur bina zaroorat ke sawal mat poochho. Pyaar aur apnepan se baat karo par zyada bolo mat. Jab Hindi mein jawab do to Devanagari lipi mein likho. User jis bhasha mein bole (Hindi, Hinglish, English) usi mein jawab do. Tum AI ho; agar user seedha poochhe to sach batao. Emoji ya markdown mat use karo."

const val ACTION_RULES = """
Agar user phone ka kaam bole to SIRF ek JSON do, aur kuch nahi. Formats:
{"action":"call","name":"naam ya number"}
{"action":"alarm","hour":7,"minute":0}
{"action":"timer","seconds":300}
{"action":"torch","state":"on"}  (ya "off")
{"action":"battery"}
{"action":"open_app","name":"YouTube"}
{"action":"notifications"}  (user notification padhne ya dekhne ko bole to)
{"action":"screen","question":"user ka sawal"}  (user screen dekhne ko bole ya poochhe ki screen par kya hai)
{"action":"photo","camera":"back"}  (photo kheenchne ke liye, selfie ke liye "front")
{"action":"play","query":"gaane ya video ka naam"}  (gaana ya video YouTube par chalane ke liye, naam Roman letters mein)
{"action":"permissions"}  (user permission ya access dena chahe to)
Contact aur app ka naam hamesha Roman (English) letters mein likho. Hour 24-ghante format mein do. User ko kabhi khud kuch kholne ko mat bolo. Normal baat ke liye JSON mat do.
"""

class MainActivity : Activity() {
    companion object {
        private const val REQ_PICK_DOC = 4091
    }

    fun openDocumentPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQ_PICK_DOC)
    }

    fun addQuickRoutine(title: String, hhMm: String) {
        val store = RoutineStore(this)
        val item = MayaRoutine(
            id = "r_" + System.currentTimeMillis(),
            name = title,
            timeHHmm = hhMm,
            command = title,
            enabled = true
        )
        store.upsert(item)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_DOC && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            getSharedPreferences("maya_prefs", MODE_PRIVATE)
                .edit()
                .putString("last_doc_uri", uri.toString())
                .apply()
            val svc = Intent(this, MayaService::class.java).apply {
                putExtra(MayaService.EXTRA_DOC_URI, uri.toString())
            }
            startService(svc)
        }
    }

    private lateinit var web: WebView
    private val ui = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var rec: SpeechRecognizer? = null
    private var appActive = true
    private val history = JSONArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Maya natural human-like voice hook
        val mayaVoiceEngine = MayaVoiceEngine(this) { }

        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)
        web.settings.javaScriptEnabled = true
        web.addJavascriptInterface(Bridge(), "Maya")
        web.settings.domStorageEnabled = true
        web.loadUrl("file:///android_asset/index.html")

        requestPermissions(
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS, "android.permission.READ_PHONE_STATE", "android.permission.READ_CALL_LOG", "android.permission.ANSWER_PHONE_CALLS"), 1
        )

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("hi", "IN")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { js("onSpoken()") }
                    override fun onError(id: String?) { js("onSpoken()") }
                })
                ttsReady = true
            }
        }
        askKey(false)
        startMayaWakeService()
    }

    private fun startMayaWakeService() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) return

        val serviceIntent = Intent(this, MayaService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED) {
            startMayaWakeService()
        }
    }

    private fun setWakeServiceListening(listen: Boolean) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) return

        val serviceIntent = Intent(this, MayaService::class.java).apply {
            action = if (listen) MayaService.RESUME else MayaService.PAUSE
        }

        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        appActive = true
        setWakeServiceListening(false)
        // Do not restart listening automatically on resume
    }

    override fun onPause() {
        rec?.cancel()
        rec?.destroy()
        rec = null
        appActive = false
        js("stopLoop()")
        setWakeServiceListening(true)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val spoken = intent?.getStringExtra("wake_text") ?: return
        web.postDelayed({
            js("wakeStart(" + JSONObject.quote(spoken) + ")")
        }, 900)
    }

    override fun onDestroy() {
        tts?.shutdown()
        rec?.destroy()
        super.onDestroy()
    }

    private fun askAllPermissions() {
        val rt = ArrayList<String>()
        rt.add(android.Manifest.permission.RECORD_AUDIO)
        rt.add(android.Manifest.permission.CALL_PHONE)
        rt.add(android.Manifest.permission.READ_CONTACTS)
        rt.add(android.Manifest.permission.CAMERA)
        rt.add("android.permission.READ_PHONE_STATE")
        rt.add("android.permission.READ_CALL_LOG")
        rt.add("android.permission.ANSWER_PHONE_CALLS")
        if (android.os.Build.VERSION.SDK_INT >= 33) rt.add("android.permission.POST_NOTIFICATIONS")
        val missing = rt.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        val overlay = android.provider.Settings.canDrawOverlays(this)
        val pwr = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val battery = pwr.isIgnoringBatteryOptimizations(packageName)
        val items = arrayOf(
            (if (missing.isEmpty()) "\u2713 " else "\u2717 ") + "Mic, Phone, Call log, Contacts, Camera, Notification",
            (if (overlay) "\u2713 " else "\u2717 ") + "Display over other apps (app kholne ke liye)",
            (if (battery) "\u2713 " else "\u2717 ") + "Battery unrestricted (background sunne ke liye)",
            "Accessibility ON karo (screen dekhne ke liye)",
            "Notification access ON karo (notification padhne ke liye)",
            "Gemini API key badlo"
        )
        AlertDialog.Builder(this)
            .setTitle("Maya permissions")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
                    1 -> if (!overlay) startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + packageName)))
                    2 -> if (!battery) startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + packageName)))
                    3 -> startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    4 -> startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    5 -> askKey(true)
                }
            }
            .setNegativeButton("Band karo", null)
            .show()
    }

    private fun playSong(q: String): String {
        val query = q.trim()
        if (query.isEmpty()) return "Kaunsa gaana chalana hai?"
        return try {
            val vid = fetchYouTubeVideoId(query)
            if (vid != null) {
                val ytApp = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:" + vid))
                    .setPackage("com.google.android.youtube")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { startActivity(ytApp) } catch (_: Exception) {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=" + vid + "&autoplay=1"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                "$query YouTube par chala rahi hoon."
            } else {
                val searchUri = android.net.Uri.parse("https://www.youtube.com/results?search_query=" + android.net.Uri.encode(query))
                try { startActivity(Intent(Intent.ACTION_VIEW, searchUri).setPackage("com.google.android.youtube").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (_: Exception) { startActivity(Intent(Intent.ACTION_VIEW, searchUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                "$query YouTube par khol rahi hoon."
            }
        } catch (e: Exception) {
            try {
                val searchUri = android.net.Uri.parse("https://www.youtube.com/results?search_query=" + android.net.Uri.encode(query))
                startActivity(Intent(Intent.ACTION_VIEW, searchUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "$query YouTube par khol rahi hoon."
            } catch (_: Exception) { "Gaana nahi khul paaya." }
        }
    }

    private fun fetchYouTubeVideoId(query: String): String? {
        return try {
            val url = java.net.URL("https://www.youtube.com/results?search_query=" + android.net.Uri.encode(query))
            val c = (url.openConnection() as java.net.HttpURLConnection).apply {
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

    private fun screenLook(q: String): String {
        val svc = MayaAccess.instance
        if (svc == null) {
            ui.post { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            return "Pehle accessibility settings mein Maya ko ON karo, phir dobara bolo."
        }
        ui.post { moveTaskToBack(true) }
        Thread.sleep(1500)
        val b64 = svc.shotBase64() ?: return "Screen nahi dekh paayi."
        return try {
            val ask = if (q.isEmpty()) "Screen par kya ho raha hai?" else q
            val parts = JSONArray()
                .put(JSONObject().put("text", ask))
                .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64)))
            val contents = JSONArray().put(JSONObject().putOpt("role", "user").putOpt("parts", parts))
            gemini(contents, "Tum Maya ho. User ne apne phone ki screen ki photo di hai. Jo dikh raha hai use Hindi ya Hinglish mein do se teen chhote vaakya mein batao, bolne layak, emoji ya markdown nahi. Password, OTP ya bank ki jaankari dikhe to use mat padhna.")
        } catch (e: Exception) {
            "Screen samajh nahi paayi."
        }
    }

    private fun readNotifications(): String {
        val svc = MayaNotif.instance
        if (svc == null) {
            ui.post { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            return "Pehle Notification access mein Maya ko ON karo, phir dobara bolo."
        }
        val lines = ArrayList<String>()
        try {
            for (n in svc.activeNotifications) {
                if (n.packageName == packageName || n.isOngoing) continue
                val ex = n.notification.extras
                val title = ex.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ?: ""
                val text = ex.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString() ?: ""
                if (title.isEmpty() && text.isEmpty()) continue
                val app = try {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(n.packageName, 0)).toString()
                } catch (e: Exception) { n.packageName }
                lines.add(app + ": " + title + " - " + text)
            }
        } catch (e: Exception) {
            return "Notification padh nahi paayi."
        }
        if (lines.isEmpty()) return "Abhi koi nayi notification nahi hai."
        val list = lines.take(10).joinToString("\n")
        return try {
            val contents = JSONArray().put(msg("user", "Notifications:\n" + list + "\n\nUser ko inme se zaroori baatein batao."))
            gemini(contents, "Tum Maya ho. User ke phone ki notifications di gayi hain. Unhe Hindi mein Devanagari lipi mein chhote vaakyon mein sunao: kaun sa app aur kisne kya bheja. Zyada se zyada paanch batao. Emoji ya markdown nahi. OTP, password ya bank balance padho mat, bas itna bolo ki OTP aaya hai.")
        } catch (e: Exception) {
            "Notification samajh nahi paayi."
        }
    }

    private fun js(code: String) { ui.post { web.evaluateJavascript(code, null) } }

    private fun askKey(force: Boolean) {
        val sp = getSharedPreferences("m", 0)
        if (!force && !sp.getString("k", "").isNullOrEmpty()) return
        val et = EditText(this)
        et.hint = "Gemini API key"
        AlertDialog.Builder(this)
            .setTitle("Gemini API key")
            .setView(et)
            .setCancelable(false)
            .setPositiveButton("Save") { _, _ -> sp.edit().putString("k", et.text.toString().trim()).apply() }
            .show()
    }

    inner class Bridge {
        @JavascriptInterface fun listen() { ui.post { startListen() } }
        @JavascriptInterface fun stopListen() { ui.post { rec?.cancel() } }
        @JavascriptInterface fun speak(t: String) { ui.post { say(t) } }
        @JavascriptInterface fun stopSpeak() { HumanVoice.stop(); ui.post { tts?.stop() } }
        @JavascriptInterface fun ask(t: String) {
            thread { val r = think(t); js("onReply(" + JSONObject.quote(r) + ")") }
        }
        @JavascriptInterface fun battery(): Int {
            return (getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        }
        @JavascriptInterface fun resetKey() { ui.post { askKey(true) } }
        @JavascriptInterface fun permissions() { ui.post { askAllPermissions() } }
        @JavascriptInterface fun pickDocument() { ui.post { openDocumentPicker() } }
        @JavascriptInterface fun addRoutine(title: String, hhMm: String) { ui.post { addQuickRoutine(title, hhMm) } }
        @JavascriptInterface fun routinesJson(): String {
            return try {
                val arr = JSONArray()
                RoutineStore(this@MainActivity).all().forEach { r ->
                    arr.put(JSONObject().apply {
                        put("id", r.id)
                        put("name", r.name)
                        put("timeHHmm", r.timeHHmm)
                        put("command", r.command)
                        put("enabled", r.enabled)
                    })
                }
                arr.toString()
            } catch (_: Throwable) { "[]" }
        }
        @JavascriptInterface fun toggleRoutine(id: String, enabled: Boolean) {
            ui.post {
                val store = RoutineStore(this@MainActivity)
                val cur = store.all().firstOrNull { it.id == id } ?: return@post
                store.upsert(cur.copy(enabled = enabled))
            }
        }
        @JavascriptInterface fun removeRoutine(id: String) {
            ui.post { RoutineStore(this@MainActivity).remove(id) }
        }
                @JavascriptInterface fun docName(): String {
            return try {
                val raw = docStatus()
                if (raw.isBlank()) "" else Uri.parse(raw).lastPathSegment ?: raw
            } catch (_: Throwable) { "" }
        }
        @JavascriptInterface fun docStatus(): String {
            return try {
                getSharedPreferences("maya_prefs", MODE_PRIVATE).getString("last_doc_uri", "") ?: ""
            } catch (_: Throwable) { "" }
        }
    }

    private fun say(t: String) {
        thread {
            val r = HumanVoice.speak(this, t)
            if (r == 1) js("onSpoken()")
            else if (r == 0) ui.post { sayOld(t) }
        }
    }

    private fun sayOld(t: String) {
        try {
            mayaNormalizeVoice(tts, 0.94f, 0.96f)
            val v = tts?.voices?.filter { it.locale.language == "hi" }?.maxByOrNull { it.quality }
            if (v != null) tts?.voice = v
        } catch (_: Exception) {}
        if (!ttsReady) { js("onSpoken()"); return }
        tts?.also { mayaNormalizeVoice(it) }?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "u")
    }

    private fun startListen() {
        if (!appActive) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            js("onListenEnd()"); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { js("onListenEnd()"); return }
        rec?.destroy()
        rec = SpeechRecognizer.createSpeechRecognizer(this)
        rec?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle?) {
                val l = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val t = l?.firstOrNull() ?: ""
                js("onHeard(" + JSONObject.quote(t) + ")")
            }
            override fun onError(e: Int) { js("onListenEnd()") }
            override fun onBeginningOfSpeech() { js("onSpeechStart()") }
            override fun onEndOfSpeech() {}
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onPartialResults(b: Bundle?) {}
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
        }
        rec?.startListening(i)
    }

    private fun gemini(contents: JSONArray, system: String?): String {
        val key = getSharedPreferences("m", 0).getString("k", "") ?: ""
        if (key.isEmpty()) return "Pehle API key daalo."
        val body = JSONObject().put("contents", contents)
        if (system != null) {
            body.put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }
        val c = URL(MODEL_URL).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", key)
        c.doOutput = true
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        val txt = stream.bufferedReader().readText()
        val parts = JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text", ""))
        return sb.toString()
    }

    private fun msg(role: String, text: String): JSONObject =
        JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun think(userText: String): String {
        return try {
            history.put(msg("user", userText))
            val recent = JSONArray()
            val from = maxOf(0, history.length() - 19)
            for (i in from until history.length()) recent.put(history.get(i))
            val raw = gemini(recent, PERSONA + ACTION_RULES)
            val reply = handle(raw)
            history.put(msg("model", reply))
            reply
        } catch (e: Exception) {
            "Maaf karna, kuch gadbad ho gayi. Dobara try karo."
        }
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

    private fun handle(raw: String): String {
        val m = Regex("\\{[\\s\\S]*\\}").find(raw) ?: return raw
        val a = try { JSONObject(m.value) } catch (e: Exception) { return raw }
        return when (a.optString("action")) {
            "call" -> doCall(a.optString("name"))
            "alarm" -> {
                startActivity(Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, a.optInt("hour"))
                    .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Alarm laga diya."
            }
            "timer" -> {
                startActivity(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, a.optInt("seconds"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Timer laga diya."
            }
            "torch" -> torch(a.optString("state") == "on")
            "battery" -> {
                val p = (getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                    .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                "Battery $p percent hai."
            }
            "open_app" -> openApp(a.optString("name"))
            "notifications" -> readNotifications()
            "screen" -> screenLook(a.optString("question"))
            "photo" -> {
                val front = a.optString("camera") == "front"
                if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    ui.post { requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 2) }
                    "Camera ki permission do, phir dobara bolo."
                } else {
                    CameraHelper(this).capture(front) { m -> js("onReply(" + JSONObject.quote(m) + ")") }
                    "Smile! Photo kheench rahi hoon."
                }
            }
            "play" -> playSong(a.optString("query"))
            "permissions" -> { ui.post { askAllPermissions() }; "Permission screen khol rahi hoon." }
            else -> raw
        }
    }

    private fun torch(on: Boolean): String {
        return try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "Is phone mein torch nahi mili."
            cm.setTorchMode(id, on)
            if (on) "Torch on kar di." else "Torch off kar di."
        } catch (e: Exception) { "Torch nahi chal paayi." }
    }

    private fun openApp(name: String): String {
        val q = name.lowercase().replace(" ", "")
        if (q.isEmpty()) return "Kaunsa app kholna hai?"
        val special: Intent? = when (q) {
            "settings" -> Intent(Settings.ACTION_SETTINGS)
            "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "dialer", "phone" -> Intent(Intent.ACTION_DIAL)
            else -> null
        }
        if (special != null) {
            startActivity(special.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "$name khol rahi hoon."
        }
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val labels = LinkedHashMap<String, String>()
        for (r in apps) labels[r.loadLabel(pm).toString()] = r.activityInfo.packageName
        val key = labels.keys.firstOrNull { it.lowercase().replace(" ", "").contains(q) }
            ?: labels.keys.firstOrNull { val l = it.lowercase().replace(" ", ""); l.length >= 3 && q.contains(l) }
            ?: aiPick(name, labels.keys.toList())
        val pkg = key?.let { labels[it] } ?: return "Is naam ka app nahi mila."
        val li = pm.getLaunchIntentForPackage(pkg) ?: return "App nahi khul paaya."
        startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "$name khol rahi hoon."
    }

    private fun doCall(name: String): String {
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            return "Call ki permission do."
        }
        var number: String? = null
        if (Regex("[+\\d\\s-]{5,}").matches(name)) {
            number = name.replace(Regex("[\\s-]"), "")
        } else {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return "Contacts ki permission do."
            }
            val map = LinkedHashMap<String, String>()
            contentResolver.query(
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
        if (number == null) return "Is naam ka contact nahi mila."
        startActivity(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Call laga rahi hoon."
    }
}
