package com.maya.ai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.*
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

class MayaService : Service() {
    companion object {
        const val PAUSE = "com.maya.ai.PAUSE"
        const val RESUME = "com.maya.ai.RESUME"
        const val ACT_OFFLINE = "com.maya.ai.OFFLINE"
        const val EXTRA_DOC_URI = "com.maya.ai.EXTRA_DOC_URI"
        const val ACT_ONLINE = "com.maya.ai.ONLINE"
        const val ACT_STOP = "com.maya.ai.STOP"
        const val ACT_ENROLL = "com.maya.ai.ENROLL"
        private const val CHANNEL = "maya_voice"
        private const val ID = 101
        private const val RATE = 16000
        private const val GRAMMAR = "[\"maya\", \"hey maya\", \"hi maya\", \"oh maya\", \"offline\", \"off line\", \"go offline\", \"stop\", \"screen\", \"click\", \"tap\", \"[unk]\"]"
    }

    @Volatile private var model: Model? = null
    @Volatile private var loading = false
    @Volatile private var paused = false
    @Volatile private var awake = false
    @Volatile private var callMode = false
    @Volatile private var busy = false
    @Volatile private var destroyed = false
    @Volatile private var enrolling = false
    private var enrollUntil = 0L
    private val enrollBuf = ByteArrayOutputStream()
    @Volatile private var dbg = "start"
    private val handler = Handler(Looper.getMainLooper())
    private val wd = Handler(Looper.getMainLooper())
    private var worker: Thread? = null
    private var callHelper: CallHelper? = null
    private var brain: Brain? = null
    private var routineStore: RoutineStore? = null
    private var docsReader: DocsReader? = null
    private var lastDocUri: android.net.Uri? = null
    private var lastRoutineMinute: String = ""

    private val watchdog = object : Runnable {
        override fun run() {
            if (!destroyed && worker?.isAlive != true) startLoop()
            checkDueRoutines()
            if (!destroyed && model == null && !loading) ensureModel()
            wd.postDelayed(this, 8000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        try {
            val f = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_AIRPLANE_MODE_CHANGED)
                addAction(android.content.Intent.ACTION_POWER_CONNECTED)
                addAction(android.content.Intent.ACTION_POWER_DISCONNECTED)
            }
            registerReceiver(MayaStateReceiver(), f)
        } catch (_: Exception) {}

        val channel = NotificationChannel(
            CHANNEL, "Maya Voice Status",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Maya microphone status"
            setSound(null, null)
            enableVibration(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        startForeground(ID, notification())
        val b = Brain(this)
        b.onVoice = { v ->
            dbg = "awaaz: " + v
            refresh()
        }
        brain = b
        callHelper = CallHelper(this)
        callHelper?.register()
        VoiceLock.init(this)
        ensureModel()
        startLoop()
        wd.postDelayed(watchdog, 8000)
    }



    private fun checkDueRoutines() {
        val store = routineStore ?: RoutineStore(this).also { routineStore = it }
        val now = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        if (now == lastRoutineMinute) return
        val due = store.dueAt(now)
        if (due.isEmpty()) return
        lastRoutineMinute = now
        for (r in due) {
            val handled = handlePhase1Command(r.command) ?: handlePhase2Command(r.command)
            val msg = handled ?: "Routine ${r.name}: ${r.command}"
            dbg = msg
            refresh()
            brain?.say(msg)
        }
    }

    fun setLastDocUri(uri: android.net.Uri?) {
        lastDocUri = uri
        try {
            getSharedPreferences("maya_prefs", MODE_PRIVATE)
                .edit()
                .putString("last_doc_uri", uri?.toString() ?: "")
                .apply()
        } catch (_: Throwable) {}
    }

    private fun handlePhase2Command(text: String): String? {
        val trimmed = text.trim()
        val lower = trimmed.lowercase()
        return when {
            lower.startsWith("deep research ") || lower.startsWith("research ") -> {
                val b = brain ?: return "Brain ready nahi hai."
                val topic = when {
                    lower.startsWith("deep research ") -> trimmed.drop("deep research ".length).trim()
                    else -> trimmed.drop("research ".length).trim()
                }
                if (topic.isEmpty()) return "Kis topic par research karni hai?"
                DeepResearch(b).run(topic)
            }
            lower == "read doc" || lower == "summarize doc" -> {
                val uri = lastDocUri ?: return "Koi document select nahi hai."
                val reader = docsReader ?: DocsReader(this).also { docsReader = it }
                val raw = reader.readText(uri)
                reader.summarizeLocal(raw)
            }
            else -> null
        }
    }

    private fun handlePhase1Command(text: String): String? {
        val b = brain ?: return null
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null

        MayaPersonality.fromCommand(trimmed)?.let { mode ->
            b.setPersonality(mode)
            dbg = "mode: ${mode.label}"
            refresh()
            return "Mode ${mode.label} kar diya."
        }

        val lower = trimmed.lowercase()
        val trigger = listOf("yaad rakho ", "remember ").firstOrNull { lower.startsWith(it) }
        if (trigger != null) {
            val fact = trimmed.substring(trigger.length).trim()
            if (fact.isNotEmpty()) {
                b.rememberFact("note", "user", fact)
                dbg = "yaad rakha"
                refresh()
                return "Yaad rakh liya."
            }
        }
        return null
    }

    private fun notification(): Notification {
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (awake) "MAYA • ONLINE" else "MAYA • OFFLINE"
        val sub = (if (paused) "App khuli hai · " else "") +
            (if (awake) "Mic chalu, bolo · " else "Mic chalu, Maya bolo · ") + dbg
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(sub)
            .setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(act(if (awake) ACT_OFFLINE else ACT_ONLINE, if (awake) "Offline" else "Online"))
            .addAction(act(ACT_STOP, "Chup"))
            .addAction(voiceAction())
            .build()
    }

    private fun act(action: String, label: String): Notification.Action {
        val i = Intent(this, MayaService::class.java).setAction(action)
        val p = PendingIntent.getService(this, action.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(android.R.drawable.ic_media_pause, label, p).build()
    }

    private fun voiceAction(): Notification.Action {
        val i = Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val p = PendingIntent.getActivity(this, 77, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(android.R.drawable.ic_btn_speak_now, "Awaaz", p).build()
    }

    private fun refresh() {
        try {
            getSystemService(NotificationManager::class.java).notify(ID, notification())
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        intent?.getStringExtra(EXTRA_DOC_URI)?.let { rawUri ->
            setLastDocUri(android.net.Uri.parse(rawUri))
        }
        when (intent?.action) {
            ACT_ENROLL -> {
                startEnroll()
            }
            ACT_OFFLINE -> {
                brain?.stopAgent()
                brain?.stopSpeaking()
                awake = false
                refresh()
            }
            ACT_ONLINE -> {
                awake = true
                refresh()
            }
            ACT_STOP -> {
                brain?.stopAgent()
                brain?.stopSpeaking()
                refresh()
            }
            PAUSE -> {
                paused = true
                refresh()
            }
            else -> {
                paused = false
                refresh()
                startLoop()
            }
        }
        return START_STICKY
    }

    private fun ensureModel() {
        if (model != null || loading) return
        loading = true
        dbg = "model load ho raha hai"
        refresh()
        StorageService.unpack(this, "model-en", "model-en",
            { m ->
                model = m
                loading = false
                dbg = "model ready"
                refresh()
            },
            { e ->
                loading = false
                dbg = "model ERROR: " + e.message
                refresh()
            })
    }

    private fun startLoop() {
        if (destroyed) return
        if (worker?.isAlive == true) return
        worker = thread { audioLoop() }
    }

    private fun audioLoop() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            dbg = "mic ki permission nahi hai"
            refresh()
            return
        }
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 16000)
            )
        } catch (e: Exception) {
            dbg = "mic error: " + e.message
            refresh()
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            dbg = "mic shuru nahi hua"
            refresh()
            try { rec.release() } catch (_: Exception) {}
            return
        }
        var vosk: Recognizer? = null
        val buf = ByteArray(3200)
        val ring = java.util.ArrayDeque<ByteArray>()
        val utt = ByteArrayOutputStream()
        var inUtt = false
        var discarding = true
        var silentChunks = 0
        var quiet = 0
        var lastConf = 0.5
        try {
            rec.startRecording()
            while (!destroyed) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) {
                    Thread.sleep(20)
                    continue
                }
                var mx = 0
                var i = 0
                while (i + 1 < n) {
                    val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xff)).toShort().toInt()
                    if (s > mx) mx = s
                    if (-s > mx) mx = -s
                    i += 2
                }
                if (mx == 0) silentChunks++ else silentChunks = 0
                if (silentChunks == 60) {
                    dbg = "mic khamosh hai (Android ne roka)"
                    refresh()
                }
                if (silentChunks == 0 && dbg.startsWith("mic khamosh")) {
                    dbg = "mic chal raha hai"
                    refresh()
                }
                if (enrolling) {
                    if (System.currentTimeMillis() < enrollUntil) {
                        if (mx > 600) {
                            val ec = buf.copyOf(n)
                            gainInPlace(ec, n, 4)
                            enrollBuf.write(ec)
                        }
                        continue
                    }
                    enrolling = false
                    finishEnroll()
                }
                val m = model ?: continue
                try {
                    val v: Recognizer = vosk ?: run {
                        val nv = try { Recognizer(m, RATE.toFloat(), GRAMMAR) } catch (e: Exception) { Recognizer(m, RATE.toFloat()) }
                        nv.setWords(true)
                        vosk = nv
                        nv
                    }
                    val speakingNow = HumanVoice.playing || System.currentTimeMillis() < HumanVoice.lastEnd + 800
                    if (busy || speakingNow || (paused && !callMode)) {
                        ring.clear()
                        utt.reset()
                        inUtt = false
                        discarding = true
                        continue
                    }
                    if (discarding) {
                        discarding = false
                        v.reset()
                    }
                    val chunk = buf.copyOf(n)
                    gainInPlace(chunk, n, 4)
                    val end = v.acceptWaveForm(chunk, n)
                    val text: String
                    val partial: String
                    if (end) {
                        val resJson = try { JSONObject(v.result) } catch (_: Exception) { null }
                        text = resJson?.optString("text", "") ?: ""
                        lastConf = wakeConf(resJson)
                        partial = ""
                    } else {
                        text = ""
                        partial = try { JSONObject(v.partialResult).optString("partial", "") } catch (_: Exception) { "" }
                    }
                    if (mx < 700) quiet++ else quiet = 0
                    val speechNow = partial.isNotEmpty() || text.isNotEmpty() || mx > 1500
                    if (!inUtt && speechNow) {
                        inUtt = true
                        quiet = 0
                        utt.reset()
                        for (c in ring) utt.write(c)
                        ring.clear()
                    }
                    if (inUtt) {
                        utt.write(chunk)
                    } else {
                        ring.addLast(chunk)
                        while (ring.size > 6) ring.poll()
                    }
                    if (inUtt && (end || quiet >= 6 || utt.size() > 480000)) {
                        val pcm = utt.toByteArray()
                        val finalText = if (end) text else partial
                        utt.reset()
                        inUtt = false
                        ring.clear()
                        quiet = 0
                        if (!end) v.reset()
                        onUtterance(finalText, pcm, if (end) lastConf else 0.5)
                    }
                } catch (e: Exception) {
                    dbg = "loop error: " + e.message
                    refresh()
                    Thread.sleep(500)
                }
            }
        } catch (e: Exception) {
            dbg = "mic band: " + e.message
            refresh()
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            try { rec.release() } catch (_: Exception) {}
            try { vosk?.close() } catch (_: Exception) {}
        }
    }

    private fun startEnroll() {
        enrollBuf.reset()
        enrollUntil = System.currentTimeMillis() + 15000
        enrolling = true
        dbg = "bolo... awaaz yaad ho rahi hai (15 second)"
        refresh()
    }

    private fun finishEnroll() {
        val pcm = enrollBuf.toByteArray()
        enrollBuf.reset()
        val m = model
        thread {
            if (m == null) {
                dbg = "model abhi load nahi hua"
                refresh()
                return@thread
            }
            if (pcm.size < 32000 * 6) {
                dbg = "bahut kam bole, dobara koshish karo"
                refresh()
                return@thread
            }
            val e = VoiceLock.embed(m, pcm)
            if (e == null) {
                dbg = VoiceLock.status
                refresh()
                return@thread
            }
            VoiceLock.saveRef(this, e.first)
            dbg = "awaaz yaad ho gayi, lock chalu"
            refresh()
            brain?.say("ठीक है, अब मैं सिर्फ़ तुम्हारी आवाज़ पर जागूँगी।")
        }
    }

    private fun isOwner(pcm: ByteArray): Boolean {
        val ref = VoiceLock.loadRef(this) ?: return true
        if (!VoiceLock.lockOn(this)) return true
        val m = model ?: return true
        val e = VoiceLock.embed(m, pcm)
        if (e == null) {
            dbg = VoiceLock.status
            refresh()
            return true
        }
        if (e.second < 40) {
            dbg = "bahut chhoti awaaz, ignore"
            refresh()
            return false
        }
        val d = VoiceLock.dist(ref, e.first)
        val thr = VoiceLock.thr(this)
        dbg = "awaaz match " + "%.2f".format(d) + " (limit " + "%.2f".format(thr) + ")"
        refresh()
        return d <= thr
    }

    private fun gainInPlace(b: ByteArray, n: Int, g: Int) {
        var i = 0
        while (i + 1 < n) {
            val v = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xff)).toShort().toInt() * g
            val c = if (v > 32767) 32767 else if (v < -32768) -32768 else v
            b[i] = (c and 0xff).toByte()
            b[i + 1] = ((c shr 8) and 0xff).toByte()
            i += 2
        }
    }

    private fun wakeConf(j: JSONObject?): Double {
        if (j == null) return 0.5
        val arr = j.optJSONArray("result") ?: return 0.5
        var mn = 1.0
        var found = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("word", "") == "maya") {
                found = true
                val c = o.optDouble("conf", 0.5)
                if (c < mn) mn = c
            }
        }
        return if (found) mn else 0.5
    }

    private fun onUtterance(text: String, pcm: ByteArray, conf: Double) {
        val t = text.lowercase().trim()
        if (t.isNotEmpty()) {
            dbg = "suna: " + t.take(25)
            refresh()
        }
        val b = brain ?: return
        if (!callMode && awake && t.isNotBlank()) {
            (handlePhase1Command(t) ?: handlePhase2Command(t))?.let { reply ->
                dbg = reply
                refresh()
                b.say(reply)
                return
            }
        }
        if (callMode) {
            if (pcm.size >= 8000 && callHelper?.isRinging() == true && !busy) {
                busy = true
                thread {
                    try {
                        callHelper?.decide(b.callIntent(pcm))
                    } finally {
                        Thread.sleep(300)
                        busy = false
                    }
                }
            }
            return
        }
        val words = t.split(" ").filter { it.isNotEmpty() }
        if (!awake) {
            val core = words.filter { it != "hey" && it != "hi" && it != "oh" }
            val durMs = pcm.size / 32
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val need = if (am.isMusicActive) 0.95 else 0.85
            val looksLikeCall = core.size == 1 && core[0] == "maya" && words.size <= 3 && durMs <= 2000 && conf >= need
            if (!looksLikeCall) return
            busy = true
            thread {
                try {
                    if (!isOwner(pcm)) return@thread
                    if (b.confirmWake(pcm, conf)) {
                        awake = true
                        refresh()
                        b.say("हाँ, बोलो।")
                    } else {
                        dbg = "Maya nahi tha, ignore kiya"
                        refresh()
                    }
                } finally {
                    Thread.sleep(400)
                    busy = false
                }
            }
            return
        }
        if (words.contains("stop")) {
            b.stopAgent()
            b.stopSpeaking()
            awake = false
            refresh()
            return
        }
        if (words.contains("offline") || (words.contains("off") && words.contains("line"))) {
            b.stopAgent()
            awake = false
            refresh()
            busy = true
            thread {
                try {
                    b.say("ठीक है, मैं ऑफलाइन जा रही हूँ।")
                } finally {
                    Thread.sleep(400)
                    busy = false
                }
            }
            return
        }
        if (pcm.size < 12000) return
        busy = true
        thread {
            try {
                if (!isOwner(pcm)) return@thread
                command(t, pcm)
            } finally {
                Thread.sleep(400)
                busy = false
            }
        }
    }

    private fun command(hint: String, pcm: ByteArray) {
        val b = brain ?: return
        if (hint.isNotBlank()) {
            handlePhase1Command(hint)?.let { reply ->
                dbg = reply
                refresh()
                b.say(reply)
                return
            }
        }
        val flag = if (hint.contains("screen")) "SCREEN"
            else if (hint.contains("click") || hint.contains("tap")) "CLICK" else ""
        val reply = b.thinkAudio(pcm, hint, flag)
        if (reply == null) {
            dbg = "gemini code: " + b.lastCode
            refresh()
            b.say(b.errorMessage())
            return
        }
        val r = reply.trim()
        if (r.isEmpty() || (r.contains("IGNORE") && r.length < 14)) return
        if (r == Brain.SLEEP) {
            b.stopAgent()
            awake = false
            refresh()
            b.say("ठीक है, मैं ऑफलाइन जा रही हूँ।")
            return
        }
        b.say(r)
    }

    fun beginCallListen() {
        handler.post {
            callMode = true
            refresh()
        }
    }

    fun endCallListen() {
        handler.post {
            callMode = false
            refresh()
        }
    }

    override fun onDestroy() {
        destroyed = true
        wd.removeCallbacksAndMessages(null)
        handler.removeCallbacksAndMessages(null)
        callHelper?.shutdown()
        brain?.shutdown()
        try { model?.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
