package ai.sammybuds.app

import ai.sammybuds.dsp.AncPolicy
import ai.sammybuds.protocol.NoiseMode
import ai.sammybuds.protocol.WearState
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.log10

/** What the user turned on. Stored on the phone only. */
data class AutoConfig(
    val smartAnc: Boolean = false,
    val sensitivity: Int = 0,            // -10..+10 dB
    val calls: Boolean = false,
    val walking: Boolean = false,
    val night: Boolean = false,
    val nightStart: Int = 23,
    val nightEnd: Int = 7,
    val nightVibe: Vibe = Vibe.FOCUS,
    val pauseOut: Boolean = false,
    val playIn: Boolean = false,
    val talk: Boolean = false,
    val hey: Boolean = true,
    val announce: Boolean = true,
    val autoEq: Boolean = false,
) {
    val anyOn get() = smartAnc || calls || walking || night || pauseOut || playIn || talk || hey || announce || autoEq
}

object AutoPrefs {
    private val _cfg = MutableStateFlow(AutoConfig())
    val cfg: StateFlow<AutoConfig> = _cfg
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return; loaded = true
        val j = runCatching { JSONObject(ctx.getSharedPreferences("auto", 0).getString("cfg", "{}")!!) }.getOrDefault(JSONObject())
        _cfg.value = AutoConfig(j.optBoolean("smartAnc"), j.optInt("sens"), j.optBoolean("calls"), j.optBoolean("walking"),
            j.optBoolean("night"), j.optInt("ns", 23), j.optInt("ne", 7), runCatching { Vibe.valueOf(j.optString("nv", "FOCUS")) }.getOrDefault(Vibe.FOCUS), j.optBoolean("po"), j.optBoolean("pi"), j.optBoolean("tk"), j.optBoolean("hy", true), j.optBoolean("an", true), j.optBoolean("ae", false))
    }

    fun update(ctx: Context, f: (AutoConfig) -> AutoConfig) {
        val c = f(_cfg.value); _cfg.value = c
        ctx.getSharedPreferences("auto", 0).edit().putString("cfg", JSONObject().put("smartAnc", c.smartAnc).put("sens", c.sensitivity)
            .put("calls", c.calls).put("walking", c.walking).put("night", c.night).put("ns", c.nightStart).put("ne", c.nightEnd)
            .put("nv", c.nightVibe.name).put("po", c.pauseOut).put("pi", c.playIn).put("tk", c.talk).put("hy", c.hey).put("an", c.announce).put("ae", c.autoEq).toString()).apply()
        if (c.anyOn) AutomationService.start(ctx) else AutomationService.stop(ctx)
    }
}

/** Live status for the UI. */
data class AutoStatus(
    val running: Boolean = false,
    val ambientDb: Double? = null,
    val ambientAt: Long = 0,
    val smartLevel: AncPolicy.Level? = null,
    val rule: String? = null,           // which automation currently owns the buds
    val walking: Boolean = false,
    val inCall: Boolean = false,
    val pausedUntil: Long = 0,
    val note: String = "",
)

object Auto {
    val status = MutableStateFlow(AutoStatus())
    val timeline = MutableStateFlow(listOf<Pair<Long, String>>())
    fun log(s: String) = timeline.update { (listOf(System.currentTimeMillis() to s) + it).take(40) }
}

/** Short bursts of the phone mic turned into one loudness number. No audio is kept or sent anywhere. */
object AmbientMeter {
    const val OFFSET_DB = 100.0   // rough dBFS -> dB SPL for phone mics; the sensitivity slider absorbs the rest

    @SuppressLint("MissingPermission")
    fun measure(ctx: Context, millis: Int = 1500): Double? {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
        val fs = 16000
        val src = if ((ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true") MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
        val min = AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching { AudioRecord(src, fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4) }.getOrNull() ?: return null
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return null }
        val buf = ShortArray(fs * millis / 1000)
        return try {
            rec.startRecording()
            var off = 0
            while (off < buf.size) { val n = rec.read(buf, off, minOf(1024, buf.size - off)); if (n <= 0) break; off += n }
            if (off < fs / 4) return null
            // 100 ms windows; use the median window so a single bang doesn't count
            val win = fs / 10
            val levels = (fs / 5 until off - win step win).map { s ->
                var e = 0.0; for (i in s until s + win) { val v = buf[i] / 32768.0; e += v * v }
                10 * log10(maxOf(e / win, 1e-12))
            }.sorted()
            if (levels.isEmpty()) null else levels[levels.size / 2] + OFFSET_DB
        } finally { runCatching { rec.stop() }; rec.release() }
    }
}

/**
 * Keeps the link to the buds and runs the automations. Priority: call > walking > night > Smart ANC.
 * When a rule takes over it snapshots the buds first and restores them when it lets go.
 * Every write goes through the engine's verified, read-back commands.
 */
class AutomationService : Service(), SensorEventListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private val policy = AncPolicy()
    private val steps = ArrayDeque<Long>()
    private var snapshot: BudsEngine.Snapshot? = null
    private var activeRule: String? = null
    private var lastOwnWrite = 0L
    private var lastSeenNoise: Int? = null
    private var lastConnectTry = 0L
    private var lastMeter = 0L
    private var lastInEar = -1
    private var pausedAt = 0L
    private var lastAutoStart = 0L
    private var lastWearPoll = 0L
    private var lastTick = System.currentTimeMillis()
    private var lastEqPkg = ""
    private var lastEqAt = 0L
    private val lowWarned = mutableMapOf<String, Int>()
    private var candidate = -1
    private var candidateSince = 0L
    private var wakeWord: WakeWord? = null
    private var lastAnnounced = ""
    private var lastAnnouncedAt = 0L
    private val phoneRx = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getStringExtra(android.telephony.TelephonyManager.EXTRA_STATE) != android.telephony.TelephonyManager.EXTRA_STATE_RINGING) return
            if (!AutoPrefs.cfg.value.announce) return
            val num = i.getStringExtra(android.telephony.TelephonyManager.EXTRA_INCOMING_NUMBER) ?: return
            if (num == lastAnnounced && System.currentTimeMillis() - lastAnnouncedAt < 20_000) return
            lastAnnounced = num; lastAnnouncedAt = System.currentTimeMillis()
            scope.launch {
                var name = Contacts.nameFor(this@AutomationService, num)
                if (name == null) { delay(700); name = LastCall.title?.takeIf { System.currentTimeMillis() - LastCall.at < 10_000 && it.any { ch -> ch.isLetter() } } }
                say(if (name != null) "Call from $name." else "Call from an unknown number ending ${num.takeLast(4).toList().joinToString(" ")}.")
                Auto.log("Announced a call")
            }
        }
    }
    private val prefs by lazy { AssistantPrefs(this) }

    private fun syncWake(c: AutoConfig) {
        val can = c.hey && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (can && wakeWord == null) {
            wakeWord = WakeWord(this, { inCall() }, { }, { heard(it) }).also { it.start() }; Auto.log("Hey Sammy is listening")
        } else if (!can && wakeWord != null) { wakeWord?.stop(); wakeWord = null; Auto.log("Hey Sammy off") }
    }

    /** A spoken command. Offline rules first, then Gemini if the user turned it on. The AI can only name approved actions. */
    private fun heard(text: String) {
        scope.launch {
            Auto.log("Heard: $text")
            val cloud = prefs.cloudOn && prefs.keys.isNotEmpty()
            val reply = LocalIntents.parse(text) ?: if (cloud) runCatching { GeminiBrain(prefs).ask(text, engine.state.value.summary(), emptyList()) }.getOrNull() else null
            if (reply == null) { say("Sorry, I didn't get that."); return@launch }
            val bg = reply.actions.filter { it is BudAction.Navigate || it is BudAction.MapSearch }
            val ran = reply.actions.filterNot { it in bg }
            val results = ran.map { engine.run(this@AutomationService, it) }
            val spoken = ran.zip(results).filter { it.first is BudAction.Play || it.first is BudAction.Call || it.first is BudAction.OpenApp || it.first is BudAction.Volume || it.first is BudAction.Torch || it.first is BudAction.Timer || it.first is BudAction.Sleep || it.first is BudAction.FindBuds || it.first is BudAction.StopRing || it.first is BudAction.Info || it.first is BudAction.Remember || it.first is BudAction.Recall || it.first is BudAction.Skill || it.first is BudAction.Remind }.map { it.second }
            bg.forEach { offerMaps(it) }
            Auto.log("Did: " + reply.actions.joinToString { it.describe() }.ifEmpty { "chat" })
            say(if (spoken.isNotEmpty()) spoken.joinToString(" ") else if (bg.isNotEmpty() && !android.provider.Settings.canDrawOverlays(this@AutomationService)) "${reply.say} Tap the notification to open Maps." else reply.say)
        }
    }

    /** Android won't let a background service open another app's screen, so Maps goes behind a one-tap notification. */
    private fun offerMaps(a: BudAction) {
        val (label, uri) = when (a) {
            is BudAction.Navigate -> "Navigate to ${a.dest}" to "google.navigation:q=" + android.net.Uri.encode(a.dest)
            is BudAction.MapSearch -> "Maps: ${a.query}" to "geo:0,0?q=" + android.net.Uri.encode(a.query)
            else -> return
        }
        if (android.provider.Settings.canDrawOverlays(this)) {      // user allowed "display over other apps": Android then lets us open Maps ourselves
            if (runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
        val pi = PendingIntent.getActivity(this, label.hashCode(), Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).setPackage("com.google.android.apps.maps"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("maps", "Sammy navigation", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(8, Notification.Builder(this, "maps").setSmallIcon(R.drawable.ic_buds).setContentTitle(label).setContentText("Tap to open in Google Maps").setContentIntent(pi).setAutoCancel(true).build())
    }
    private val voice by lazy { Voice(this) }
    private fun tnow0() = System.currentTimeMillis()
    private fun say(t: String) { Skills.lastSaid = t; WakeState.pause(2800 + t.length * 70L); runCatching { voice.say(t) } }
    private var wasCall = false
    private var musicBeforeCall = false
    private var lastMediaAct = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AutoPrefs.load(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Sammy automations", NotificationManager.IMPORTANCE_LOW))
        val types = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
            (if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) else 0
        runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(ID, note("Starting"), types) else startForeground(ID, note("Starting")) }
            .onFailure { Auto.log("Couldn't start in the background: ${it.message?.take(60)}"); stopSelf(); return }
        if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED) {
            (getSystemService(SENSOR_SERVICE) as SensorManager).let { sm ->
                sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
            }
        }
        runCatching { registerReceiver(phoneRx, android.content.IntentFilter(android.telephony.TelephonyManager.ACTION_PHONE_STATE_CHANGED), Context.RECEIVER_EXPORTED) }
        Alias.load(this)
        Auto.status.update { it.copy(running = true) }
        Auto.log("Automations on")
        loop = scope.launch { run() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        loop?.cancel(); runCatching { unregisterReceiver(phoneRx) }; wakeWord?.stop(); runCatching { voice.shutdown() }
        (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        val snap = snapshot
        if (snap != null) CoroutineScope(Dispatchers.IO).launch { engine.restore(snap) }
        Auto.status.update { AutoStatus() }
        Auto.log("Automations off")
        super.onDestroy()
    }

    override fun onSensorChanged(e: SensorEvent) { synchronized(steps) { steps.addLast(System.currentTimeMillis()); while (steps.size > 200) steps.removeFirst() } }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun stepsIn(ms: Long): Int { val now = System.currentTimeMillis(); return synchronized(steps) { steps.count { now - it < ms } } }

    private var walking = false
    private fun walkingNow(): Boolean {
        walking = if (walking) stepsIn(40_000) >= 4 else stepsIn(20_000) >= 14
        return walking
    }

    private fun inCall(): Boolean = (getSystemService(AUDIO_SERVICE) as AudioManager).mode.let { it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION || it == AudioManager.MODE_RINGTONE }

    private fun nightNow(c: AutoConfig): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (c.nightStart <= c.nightEnd) h in c.nightStart until c.nightEnd else h >= c.nightStart || h < c.nightEnd
    }

    private suspend fun run() {
        while (scope.isActive) {
            val c = AutoPrefs.cfg.value
            val s = engine.state.value
            val now = System.currentTimeMillis()
            syncWake(c)

            if (s.link != Link.CONNECTED) {
                if (now - lastConnectTry > 15_000) { lastConnectTry = now; engine.connectNow() }
                setNote("Waiting for the buds"); delay(3000); continue
            }

            // A noise change we didn't make = the user (app, tile or bud gesture). Smart ANC backs off for 10 min.
            val noise = s.noise?.value
            if (noise != null && lastSeenNoise != null && noise != lastSeenNoise && now - lastOwnWrite > 8000) {
                policy.userChanged(now)
                Auto.status.update { it.copy(pausedUntil = now + 10 * 60_000) }
                Auto.log("You changed noise control: Smart ANC pauses 10 min")
            }
            lastSeenNoise = noise

            // Smart music. realme Link does not pause or resume music itself (no media-key code anywhere in the app): the buds'
            // firmware does it with their own ear-detect switch. Doing it here as well made two controllers fight, so the music
            // flipped on and off. Sammy now leaves pause/resume to the buds and only does what the firmware cannot: START music
            // when you put the buds in and nothing is playing (not on a call, not in your night hours).
            if (c.playIn && now - lastWearPoll > 4000) { lastWearPoll = now; engine.refreshWear() }
            val raw = engine.state.value.wear?.value?.values?.count { it == WearState.IN_EAR } ?: -1
            if (raw >= 0 && raw != candidate) { candidate = raw; candidateSince = now }
            val inEar = when { raw < 0 -> -1; lastInEar < 0 -> raw; now - candidateSince >= 3000 -> candidate; else -> lastInEar }   // must stay the same 3 s
            if (c.playIn && inEar >= 0 && lastInEar >= 0 && inEar != lastInEar) {
                Auto.log("Buds in ear: $lastInEar -> $inEar")
                val sleeping = c.night && nightNow(c)
                if (inEar > 0 && lastInEar == 0 && !inCall() && !sleeping && now - lastAutoStart > 3 * 60_000) {
                    delay(6000)                                           // give the buds' own resume a chance first
                    if (!Media.isPlaying(this) && !inCall()) {
                        lastAutoStart = System.currentTimeMillis()
                        if (c.talk) { say("Hi. Playing your music."); delay(1800) }
                        if (SpotifyApi.connected.value) SpotifyApi.play(this, null).let { r -> if (!r.startsWith("Playing")) Media.play(this) } else Media.play(this)
                        Auto.log("Buds in: nothing was playing, music started")
                    } else Auto.log("Buds in: music already playing (buds resumed it)")
                }
            }
            if (inEar >= 0) lastInEar = inEar
            val call = c.calls && inCall()
            val walk = c.walking && walkingNow()
            val night = c.night && nightNow(c)
            val want = when { call -> "call"; walk -> "walk"; night -> "night"; else -> null }
            Auto.status.update { it.copy(walking = walk, inCall = call) }

            if (want != activeRule) {
                if (activeRule == null) snapshot = engine.snapshot()
                lastOwnWrite = now
                val ok = when (want) {
                    "call" -> engine.applyVibe(Vibe.CALLS)
                    "walk" -> engine.setNoise(NoiseMode.TRANSPARENCY)
                    "night" -> engine.applyVibe(c.nightVibe)
                    else -> snapshot?.let { engine.restore(it) } ?: true
                }
                lastOwnWrite = System.currentTimeMillis(); lastSeenNoise = engine.state.value.noise?.value
                Auto.log(when (want) {
                    "call" -> "Call started: Calls mode (voice boost, aware)"
                    "walk" -> "You're walking: switched to Aware for safety"
                    "night" -> "Night: ${c.nightVibe.label} on"
                    else -> "${ruleName(activeRule)} ended: your settings are back"
                } + if (ok) "" else " (failed: ${engine.state.value.message.take(60)})")
                if (want == null) snapshot = null
                activeRule = want
                Auto.status.update { it.copy(rule = want) }
                policy.reset()
            }

            // Smart ANC: only while nothing else owns the buds, ANC is on, a bud is in an ear, and not in a call.
            val wornIn = s.wear?.value?.values?.any { it == WearState.IN_EAR } == true
            val mode = noise?.let { NoiseMode.of(it) }
            val paused = Auto.status.value.pausedUntil > now
            if (c.smartAnc && activeRule == null && (mode?.isAnc == true || mode == NoiseMode.TRANSPARENCY) && wornIn && !inCall() && !paused && !WakeState.busy && now - lastMeter > 20_000) {
                lastMeter = now
                WakeState.pause(3500); delay(500)
                val db = AmbientMeter.measure(this@AutomationService)
                if (db != null) {
                    policy.sensitivityDb = c.sensitivity.toDouble()
                    val cur = when (mode) { NoiseMode.ANC_LIGHT -> AncPolicy.Level.LIGHT; NoiseMode.ANC_MEDIUM -> AncPolicy.Level.MEDIUM; else -> AncPolicy.Level.DEEP }
                    Auto.status.update { it.copy(ambientDb = db, ambientAt = now, smartLevel = cur) }
                    policy.offer(cur, db, now)?.let { t ->
                        val m = when (t) { AncPolicy.Level.LIGHT -> NoiseMode.ANC_LIGHT; AncPolicy.Level.MEDIUM -> NoiseMode.ANC_MEDIUM; AncPolicy.Level.DEEP -> NoiseMode.ANC }
                        lastOwnWrite = now
                        val ok = engine.setNoise(m)
                        lastOwnWrite = System.currentTimeMillis(); lastSeenNoise = engine.state.value.noise?.value
                        Auto.status.update { it.copy(smartLevel = if (ok) t else cur) }
                        Auto.log("Room ≈ %.0f dB: ANC %s%s".format(db, t.name.lowercase(), if (ok) "" else " (failed)"))
                    }
                }
            }
            setNote(statusLine(c))
            // Auto EQ by app: video and podcast apps get Clear Vocals, music apps get Clear Bass. Only when you turn it on; at most once per 30 s.
            if (c.autoEq && engine.state.value.link == Link.CONNECTED) Media.now.value?.takeIf { it.playing }?.let { np ->
                if (np.pkg != lastEqPkg && tnow0() - lastEqAt > 30_000) {
                    lastEqPkg = np.pkg; lastEqAt = tnow0()
                    val speech = listOf("youtube", "netflix", "primevideo", "hotstar", "podcast", "audible", "jiocinema", "zee5", "sonyliv", "mxtech").any { np.pkg.contains(it) } && !np.pkg.contains("music")
                    val want = if (speech) ai.sammybuds.protocol.EqPreset.CLEAR_VOCALS else ai.sammybuds.protocol.EqPreset.CLEAR_BASS
                    if (engine.state.value.eq?.value != want.id) { engine.selectEq(want.id); Auto.log("EQ ${want.label} for ${np.app}") }
                }
            }
            // Usage stats + low-battery voice alerts (one announcement per side per 20% drop, only while that bud is in an ear)
            val tnow = System.currentTimeMillis()
            if (engine.state.value.wear?.value?.values?.any { it == WearState.IN_EAR } == true) Stats.addWear(this, (tnow - lastTick).coerceIn(0, 5000))
            lastTick = tnow
            if (c.announce) engine.state.value.battery?.value?.let { b ->
                listOf("left" to b.left, "right" to b.right, "case" to b.case).forEach { (n, lv) ->
                    val pc = lv?.percent ?: return@forEach
                    if (lv.charging) { lowWarned.remove(n); return@forEach }
                    val step = if (pc <= 10) 10 else if (pc <= 20) 20 else 100
                    if (step < 100 && (lowWarned[n] ?: 100) > step && (n == "case" || engine.state.value.wear?.value?.get(n) == WearState.IN_EAR)) {
                        lowWarned[n] = step; say("Your $n ${if (n == "case") "" else "bud "}battery is at $pc percent.".replace("  ", " ")); Auto.log("Low battery: $n $pc%")
                    }
                }
            }
            delay(2000)
        }
    }

    private fun ruleName(r: String?) = when (r) { "call" -> "Call"; "walk" -> "Walking"; "night" -> "Night"; else -> "Rule" }

    private fun statusLine(c: AutoConfig): String {
        val st = Auto.status.value
        return when {
            st.rule != null -> "${ruleName(st.rule)} mode active"
            st.pausedUntil > System.currentTimeMillis() -> "Smart ANC paused (you changed it)"
            c.smartAnc && st.ambientDb != null -> "Smart ANC · room ≈ %.0f dB · %s".format(st.ambientDb, st.smartLevel?.name?.lowercase() ?: "")
            else -> "Watching for calls, walking and night"
        }
    }

    private var lastNote = ""
    private fun setNote(t: String) {
        Auto.status.update { it.copy(note = t) }
        if (t == lastNote) return; lastNote = t
        getSystemService(NotificationManager::class.java).notify(ID, note(t))
    }

    private fun note(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_buds).setContentTitle("Sammy is looking after your buds")
            .setContentText(text).setOngoing(true).setContentIntent(pi).build()
    }

    companion object {
        private const val CH = "auto"; private const val ID = 7
        fun start(ctx: Context) { runCatching { ctx.startForegroundService(Intent(ctx, AutomationService::class.java)) }.onFailure { Auto.log("Couldn't start: ${it.message?.take(60)}") } }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, AutomationService::class.java)) }
    }
}
