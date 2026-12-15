package ai.sammybuds.app

import ai.sammybuds.protocol.EqPreset
import ai.sammybuds.protocol.NoiseMode
import ai.sammybuds.protocol.Switch
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.speech.tts.TextToSpeech
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The only things the assistant can make the buds do. The AI never produces bytes: it names one of
 * these typed actions, and each runs through the same verified, read-back engine calls the UI uses.
 */
sealed class BudAction {
    data class Noise(val mode: NoiseMode) : BudAction()
    data class ApplyVibe(val vibe: Vibe) : BudAction()
    data class Eq(val preset: EqPreset) : BudAction()
    data class Toggle(val sw: Switch, val on: Boolean) : BudAction()
    data class SmartAnc(val on: Boolean) : BudAction()
    data class CustomEq(val gains: IntArray) : BudAction() {
        override fun equals(other: Any?) = other is CustomEq && other.gains.contentEquals(gains)
        override fun hashCode() = gains.contentHashCode()
    }
    data object Battery : BudAction()
    // Phone actions: still a closed, typed list. The AI names one, the app runs the matching Android intent.
    data class Play(val query: String?) : BudAction()
    data object Pause : BudAction()
    data object Next : BudAction()
    data object Prev : BudAction()
    data class Call(val who: String) : BudAction()
    data class OpenApp(val name: String) : BudAction()
    data object FindBuds : BudAction()
    data object StopRing : BudAction()
    data class Info(val kind: String) : BudAction()
    data class Remember(val text: String) : BudAction()
    data object Recall : BudAction()
    data class Skill(val id: String, val arg: String) : BudAction()
    data class Remind(val minutes: Int, val msg: String) : BudAction()
    data class Sleep(val minutes: Int) : BudAction()
    data class Volume(val how: String) : BudAction()
    data class Torch(val on: Boolean?) : BudAction()
    data class Timer(val minutes: Int) : BudAction()
    data class Navigate(val dest: String) : BudAction()
    data class MapSearch(val query: String) : BudAction()

    fun describe() = when (this) {
        is Noise -> "Noise: ${mode.label}"; is ApplyVibe -> "Vibe: ${vibe.label}"; is Eq -> "EQ: ${preset.label}"
        is Toggle -> "${sw.label}: ${if (on) "on" else "off"}"; is SmartAnc -> "Smart ANC ${if (on) "on" else "off"}"
        is CustomEq -> "Custom EQ ${gains.joinToString("/")}"; Battery -> "Battery check"
        is Play -> if (query == null) "Play music" else "Play: $query"; Pause -> "Pause"; Next -> "Next song"; Prev -> "Previous song"
        is Call -> "Call: $who"; is OpenApp -> "Open: $name"; is FindBuds -> "Find my buds"; is StopRing -> "Stop ringing"; is Info -> "Info: $kind"; is Remember -> "Remember"; is Recall -> "Recall"; is Skill -> "Skill: $id"; is Remind -> "Reminder: $msg"; is Sleep -> "Sleep timer: $minutes min"; is Volume -> "Volume: $how"; is Torch -> "Flashlight"; is Timer -> "Timer: $minutes min"; is Navigate -> "Navigate: $dest"; is MapSearch -> "Maps: $query"
    }
}

data class AssistantReply(val say: String, val actions: List<BudAction>, val source: String)

/** Offline, instant, free: keyword rules in English plus common Hindi/Telugu words. */
object LocalIntents {
    private fun has(t: String, vararg w: String) = w.any { t.contains(it) }

    private val generic = setOf("music", "some music", "a song", "song", "songs", "something", "spotify", "my music", "some songs")
    private fun phone(t: String): Pair<BudAction, String>? {
        Regex("""^(?:please )?(?:set )?(?:a )?sleep timer (?:for )?(\d+) ?(?:min|minute|minutes)$""").find(t)?.let { return BudAction.Sleep(it.groupValues[1].toInt()) to "Sleep timer." }
        if (Regex("""^(?:please )?(?:cancel|stop) (?:the )?sleep timer$""").matches(t)) return BudAction.Sleep(0) to "Sleep timer cancelled."
        Skills.parse(t)?.let { return it }
        if (Regex("""^(?:what(?:'s| is) the time|what time is it|time please)$""").matches(t)) return BudAction.Info("time") to "Time."
        if (Regex("""^(?:what(?:'s| is) (?:the )?(?:date|day)(?: today)?|what day is it)$""").matches(t)) return BudAction.Info("date") to "Date."
        if (Regex("""^(?:what(?:'s| is) (?:this|that|playing)(?: song)?|which song is this|what song is this|who sings this)$""").matches(t)) return BudAction.Info("song") to "Song."
        Regex("""^(?:please )?remember (?:that )?(.+)$""").find(t)?.let { return BudAction.Remember(it.groupValues[1].trim()) to "Noted." }
        if (Regex("""^(?:what did i (?:ask you to )?remember|what do you remember|read my notes)$""").matches(t)) return BudAction.Recall to "Notes."
        Regex("""^remind me (?:to )?(.+?) in (\d+) ?(?:min|minute|minutes)$""").find(t)?.let { return BudAction.Remind(it.groupValues[2].toInt(), it.groupValues[1].trim()) to "Reminder." }
        if (Regex("""^(?:please )?stop (?:the )?(?:ringing|ring|tone)$""").matches(t)) return BudAction.StopRing to "Stopped."
        if (Regex("""^(?:please )?(?:find|ring|locate) (?:my )?(?:buds|earbuds|earphones)$""").matches(t)) return BudAction.FindBuds to "Ringing your buds."
        Regex("""^(?:please )?(?:open|launch|start) (.+)$""").find(t)?.let { return BudAction.OpenApp(it.groupValues[1].trim()) to "Opening ${it.groupValues[1].trim()}." }
        Regex("""^(?:please )?(?:turn |switch )?(?:the )?(?:flash ?light|torch) ?(on|off)?$""").find(t)?.let { m -> return BudAction.Torch(when (m.groupValues[1]) { "on" -> true; "off" -> false; else -> null }) to "Flashlight." }
        Regex("""^(?:please )?(?:set )?(?:a )?timer (?:for )?(\d+) ?(?:min|minute|minutes)$""").find(t)?.let { return BudAction.Timer(it.groupValues[1].toInt()) to "Timer." }
        Regex("""^(?:please )?(?:set )?(?:the )?volume (?:to )?(up|down|mute|\d+)(?: ?percent| ?%)?$""").find(t)?.let { return BudAction.Volume(it.groupValues[1]) to "Volume." }
        if (t == "volume up" || t == "louder") return BudAction.Volume("up") to "Louder."
        if (t == "volume down" || t == "quieter") return BudAction.Volume("down") to "Quieter."
        Regex("""^(?:please )?(?:call|phone|dial|ring) (.+)$""").find(t)?.let { return BudAction.Call(it.groupValues[1].trim()) to "Calling ${it.groupValues[1].trim()}." }
        Regex("""^(?:please )?(?:navigate|directions?|route|take me|drive|go)(?: me)?(?: to| towards)? (.+)$""").find(t)?.let { return BudAction.Navigate(it.groupValues[1].trim()) to "Starting navigation." }
        Regex("""^(?:find|show|search)(?: me)?(?: the)? (?:nearest |nearby |closest )?(.+?)(?: near me| nearby| around me)$""").find(t)?.let { return BudAction.MapSearch(it.groupValues[1] + " near me") to "Opening Maps." }
        Regex("""^(?:nearest|nearby|closest) (.+)$""").find(t)?.let { return BudAction.MapSearch(it.groupValues[1] + " near me") to "Opening Maps." }
        if (has(t, "next song", "next track", "skip") && t.length < 24) return BudAction.Next to "Next."
        if (has(t, "previous song", "previous track", "last song", "go back a song") && t.length < 28) return BudAction.Prev to "Previous."
        if (Regex("""^(?:please )?(?:pause|stop|stop the music|pause music|pause the music|stop music)$""").matches(t)) return BudAction.Pause to "Paused."
        Regex("""^(?:please )?play (?:me )?(.+?)(?: on spotify)?$""").find(t)?.let { m ->
            val q = Alias.apply(m.groupValues[1].trim().replace(Regex("(?: for me| please| now| right now)$"), "").trim())
            return if (q in generic || Regex("^(?:some |any |my |a |the )?(?:music|songs?|tunes?|something|anything|a song)$").matches(q)) BudAction.Play(null) to "Playing." else BudAction.Play(q) to "Playing $q."
        }
        if (t == "play" || t == "resume" || t == "play music" || t == "start music") return BudAction.Play(null) to "Playing."
        return null
    }

    fun parse(raw: String): AssistantReply? {
        val t = raw.lowercase(Locale.ROOT).trim()
        val acts = mutableListOf<BudAction>()
        phone(t)?.let { return AssistantReply(it.second, listOf(it.first), "on-device") }
        Vibe.entries.firstOrNull { t.contains(it.label.lowercase()) && has(t, "mode", "vibe", "on", "start", "set", "chalu", "karo", it.label.lowercase()) }
            ?.let { acts += BudAction.ApplyVibe(it) }
        when {
            has(t, "smart anc", "auto anc", "adaptive") -> acts += BudAction.SmartAnc(!has(t, " off", "disable", "stop"))
            has(t, "medium anc", "medium noise", "anc medium") -> acts += BudAction.Noise(NoiseMode.ANC_MEDIUM)
            has(t, "light anc", "light noise", "anc light", "low anc") -> acts += BudAction.Noise(NoiseMode.ANC_LIGHT)
            has(t, "transparen", "aware", "ambient", "hear outside", "hear people", "bahar") -> acts += BudAction.Noise(NoiseMode.TRANSPARENCY)
            has(t, "anc off", "noise off", "turn off anc", "disable anc", "noise control off") -> acts += BudAction.Noise(NoiseMode.OFF)
            has(t, "anc", "noise cancel", "cancel noise", "silence", "block noise", "shant", "quiet") && acts.none { it is BudAction.ApplyVibe } ->
                acts += BudAction.Noise(NoiseMode.ANC)
        }
        EqPreset.entries.firstOrNull { t.contains(it.label.lowercase()) }?.let { acts += BudAction.Eq(it) }
        val off = has(t, " off", "disable", "stop", "band karo", "remove")
        mapOf(Switch.DYNAMIC_BASS to listOf("dynamic bass"), Switch.SPATIAL_3D to listOf("3d", "spatial"),
            Switch.GAME_MODE to listOf("game mode", "gaming", "low latency"), Switch.WIND_REDUCTION to listOf("wind"),
            Switch.VOICE_ENHANCE to listOf("voice boost", "voice enhance")).forEach { (sw, words) ->
            if (words.any { t.contains(it) } && acts.none { it is BudAction.ApplyVibe }) acts += BudAction.Toggle(sw, !off)
        }
        if (has(t, "battery", "charge", "charging")) acts += BudAction.Battery
        if (acts.isEmpty()) return null
        return AssistantReply("On it.", acts.distinct(), "on-device")
    }
}

/** AES-GCM with a non-exportable Android Keystore key. Keys never sit in plain storage. */
object SecureStore {
    private const val ALIAS = "sammy-secrets"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun put(ctx: Context, name: String, value: String) {
        val p = ctx.getSharedPreferences("secure", 0).edit()
        if (value.isBlank()) { p.remove(name).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(value.toByteArray())
        p.putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }
    fun get(ctx: Context, name: String): String = runCatching {
        val raw = Base64.decode(ctx.getSharedPreferences("secure", 0).getString(name, null) ?: return "", Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)) }
        String(c.doFinal(raw, 12, raw.size - 12))
    }.getOrDefault("")
}

/** Assistant settings. Keys are Keystore-encrypted; everything else is plain prefs. */
class AssistantPrefs(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("assistant", Context.MODE_PRIVATE)

    init { // one-time move of keys saved by older builds out of plain storage
        listOf("key" to "gemini1", "key2" to "gemini2").forEach { (old, new) ->
            p.getString(old, null)?.takeIf { it.isNotBlank() }?.let { SecureStore.put(ctx, new, it) }
            p.edit().remove(old).apply()
        }
    }

    var primaryKey: String get() = SecureStore.get(ctx, "gemini1"); set(v) = SecureStore.put(ctx, "gemini1", v.trim())
    var backupKey: String get() = SecureStore.get(ctx, "gemini2"); set(v) = SecureStore.put(ctx, "gemini2", v.trim())
    val keys get() = listOf(primaryKey, backupKey).filter { it.isNotBlank() }
    var cloudOn: Boolean get() = p.getBoolean("cloud", true); set(v) = p.edit().putBoolean("cloud", v).apply()
    var model: String get() = p.getString("model", "") ?: ""; set(v) = p.edit().putString("model", v.trim()).apply()
    var speak: Boolean get() = p.getBoolean("speak", true); set(v) = p.edit().putBoolean("speak", v).apply()
    var useMemory: Boolean get() = p.getBoolean("mem", true); set(v) = p.edit().putBoolean("mem", v).apply()

    /** User-controlled memory: short facts the user chose to save. Shown, editable, deletable. */
    var memory: List<String>
        get() = JSONArray(p.getString("memory", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }
        set(v) = p.edit().putString("memory", JSONArray(v.take(30)).toString()).apply()

    // Usage today, per slot (counts only, no content)
    private fun day() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    fun countUse(slot: Int, ok: Boolean, code: Int? = null) {
        val k = "u${day()}_$slot"
        val j = JSONObject(p.getString(k, "{}")!!)
        j.put(if (ok) "ok" else "err", j.optInt(if (ok) "ok" else "err") + 1); code?.let { j.put("last", it) }
        p.edit().putString(k, j.toString()).apply()
    }
    fun usage(slot: Int): JSONObject = JSONObject(p.getString("u${day()}_$slot", "{}")!!)
}

data class ProbeResult(val ok: Boolean, val models: List<String>, val chosen: String?, val latencyMs: Long?, val message: String)

/**
 * Optional cloud brain: Google Gemini API with the user's own keys.
 * Backup key policy: used only when the primary fails for a reason other than quota (network, server,
 * invalid key). A quota error (429) is reported as-is: the second key is not used to get around limits.
 */
class GeminiBrain(private val prefs: AssistantPrefs) {
    class HttpError(val code: Int, msg: String) : IllegalStateException(msg)

    companion object {
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        /** Quick replies: buds commands don't need long reasoning. */
        private val FAST get() = JSONObject().put("thinkingLevel", "minimal")

        fun listModels(key: String): List<String> {
            val c = URL("$BASE/models?pageSize=200").openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 20000; c.setRequestProperty("x-goog-api-key", key)
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            if (code !in 200..299) throw HttpError(code, errMsg(code, txt))
            val arr = JSONObject(txt).optJSONArray("models") ?: JSONArray()
            return (0 until arr.length()).map { arr.getJSONObject(it) }
                .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "generateContent" } } == true }
                .map { it.optString("name").removePrefix("models/") }
        }

        /** Newest general-purpose Flash model in the list (not image/tts/live variants). */
        fun pick(names: List<String>): String? {
            val usable = names.filter { n -> listOf("image", "tts", "audio", "live", "embedding", "vision", "exp", "thinking", "robotics", "computer").none { n.contains(it) } }
            fun ver(n: String) = Regex("""gemini-(\d+(?:\.\d+)?)""").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            // Measured on this phone: flash-lite replies in ~1 s, the newest full Flash took 20–27 s. Prefer stable flash-lite.
            val lite = usable.filter { it.contains("flash-lite") && !it.contains("preview") }
            val flash = lite.ifEmpty { usable.filter { it.contains("flash") && !it.contains("lite") } }
            return (flash.ifEmpty { usable.filter { it.contains("flash") } }.ifEmpty { usable.filter { it.startsWith("gemini") } })
                .sortedWith(compareByDescending<String> { ver(it) }.thenBy { it.contains("preview") }.thenBy { it.length }).firstOrNull()
        }

        fun errMsg(code: Int, txt: String): String {
            val m = runCatching { JSONObject(txt).optJSONObject("error")?.optString("message") }.getOrNull() ?: txt.take(160)
            return when (code) {
                429 -> "Quota reached for this key (HTTP 429). Free-tier limits reset over time. $m"
                401, 403 -> "Key refused (HTTP $code). $m"
                else -> "HTTP $code: $m"
            }.take(220)
        }

        /** Checks one key on its own: model list + one tiny request. Never logs the key. */
        suspend fun probe(key: String): ProbeResult = withContext(Dispatchers.IO) {
            try {
                val models = listModels(key)
                val chosen = pick(models) ?: return@withContext ProbeResult(false, models, null, null, "No text model available for this key")
                val t0 = System.currentTimeMillis()
                post(key, chosen, JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", "Reply with OK")))))
                    .put("generationConfig", JSONObject().put("thinkingConfig", FAST)))
                ProbeResult(true, models, chosen, System.currentTimeMillis() - t0, "Working")
            } catch (e: HttpError) { ProbeResult(false, emptyList(), null, null, e.message ?: "HTTP ${e.code}") }
            catch (e: Exception) { ProbeResult(false, emptyList(), null, null, "Network: ${e.message?.take(80)}") }
        }

        private fun post(key: String, model: String, body: JSONObject): String {
            val c = URL("$BASE/models/$model:generateContent").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 45000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            val gen = body.optJSONObject("generationConfig")
            if (code == 400 && gen?.has("thinkingConfig") == true) { // model doesn't take this setting: retry with its default
                gen.remove("thinkingConfig"); return post(key, model, body)
            }
            if (code !in 200..299) throw HttpError(code, errMsg(code, txt))
            return JSONObject(txt).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
                .let { parts -> (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") } }
        }

        /** Validates the model's JSON against the allowlist; anything unknown is dropped, never sent. */
        fun parseReply(json: String, source: String): AssistantReply {
            val o = JSONObject(json.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
            val acts = mutableListOf<BudAction>()
            val arr = o.optJSONArray("actions") ?: JSONArray()
            for (i in 0 until minOf(arr.length(), 6)) {
                val a = arr.optJSONObject(i) ?: continue
                when (a.optString("type")) {
                    "noise" -> when (a.optString("value")) {
                        "anc" -> NoiseMode.ANC; "anc_medium" -> NoiseMode.ANC_MEDIUM; "anc_light" -> NoiseMode.ANC_LIGHT
                        "aware" -> NoiseMode.TRANSPARENCY; "off" -> NoiseMode.OFF; else -> null
                    }?.let { acts += BudAction.Noise(it) }
                    "vibe" -> Vibe.entries.firstOrNull { it.name == a.optString("value") }?.let { acts += BudAction.ApplyVibe(it) }
                    "eq" -> EqPreset.entries.firstOrNull { it.name == a.optString("value") }?.let { acts += BudAction.Eq(it) }
                    "switch" -> Vibe.MANAGED.firstOrNull { it.name == a.optString("id") }?.let { acts += BudAction.Toggle(it, a.optBoolean("on", true)) }
                    "smart_anc" -> acts += BudAction.SmartAnc(a.optBoolean("on", true))
                    "custom_eq" -> a.optJSONArray("gains")?.takeIf { it.length() == 6 }?.let { g ->
                        val v = IntArray(6) { g.optInt(it, 99) }
                        if (v.all { it in -6..6 }) acts += BudAction.CustomEq(v)
                    }
                    "battery" -> acts += BudAction.Battery
                    "play" -> acts += BudAction.Play(a.optString("query").takeIf { it.isNotBlank() }?.take(120))
                    "pause" -> acts += BudAction.Pause
                    "next" -> acts += BudAction.Next
                    "previous" -> acts += BudAction.Prev
                    "sleep_timer" -> a.optInt("minutes", -1).takeIf { it in 0..480 }?.let { acts += BudAction.Sleep(it) }
                    "info" -> a.optString("kind").takeIf { it in listOf("time", "date", "song") }?.let { acts += BudAction.Info(it) }
                    "remember" -> a.optString("text").takeIf { it.isNotBlank() }?.let { acts += BudAction.Remember(it.take(200)) }
                    "recall" -> acts += BudAction.Recall
                    "skill" -> a.optString("id").takeIf { it in listOf("mute","maxvol","phonebat","camera","btset","wifiset","alarms","coin","dice","rand","joke","repeat","listened","morning","night","focus","gym","help") }?.let { acts += BudAction.Skill(it, "") }
                    "remind" -> a.optInt("minutes", 0).takeIf { it in 1..720 }?.let { m -> acts += BudAction.Remind(m, a.optString("msg").take(60)) }
                    "find_buds" -> acts += BudAction.FindBuds
                    "stop_ring" -> acts += BudAction.StopRing
                    "open_app" -> a.optString("name").takeIf { it.isNotBlank() }?.let { acts += BudAction.OpenApp(it.take(60)) }
                    "volume" -> a.optString("how").takeIf { it.isNotBlank() }?.let { acts += BudAction.Volume(it.take(8)) }
                    "torch" -> acts += BudAction.Torch(if (a.has("on")) a.optBoolean("on") else null)
                    "timer" -> a.optInt("minutes", 0).takeIf { it in 1..720 }?.let { acts += BudAction.Timer(it) }
                    "call" -> a.optString("who").takeIf { it.isNotBlank() }?.let { acts += BudAction.Call(it.take(80)) }
                    "navigate" -> a.optString("dest").takeIf { it.isNotBlank() }?.let { acts += BudAction.Navigate(it.take(160)) }
                    "map_search" -> a.optString("query").takeIf { it.isNotBlank() }?.let { acts += BudAction.MapSearch(it.take(160)) }
                }
            }
            val one = acts.filter { it !is BudAction.Play }.toMutableList(); acts.firstOrNull { it is BudAction.Play }?.let { one += it }
            return AssistantReply(o.optString("say", "Done."), one, source)
        }
    }

    private val system = """
        You are Sammy, the assistant inside an independent companion app for realme Buds T310 earbuds. Warm, brief, useful.
        You can chat about anything, explain, translate (Telugu/Hindi/English and more), troubleshoot the buds, and change them.
        Reply ONLY with JSON: {"say": "<reply, spoken aloud, keep under 60 words unless asked for detail>", "actions": [ ... ]}.
        Allowed actions (none if just chatting):
        {"type":"noise","value":"anc"|"anc_medium"|"anc_light"|"aware"|"off"}
        {"type":"vibe","value":"DAILY"|"BEAST"|"CINEMA"|"GAMER"|"FOCUS"|"AWARE"|"CALLS"|"CHILL"}
        {"type":"eq","value":"NATURE_BALANCE"|"BASS_BOOST"|"CLEAR_VOCALS"|"CLEAR_BASS"}
        {"type":"switch","id":"DYNAMIC_BASS"|"SPATIAL_3D"|"GAME_MODE"|"WIND_REDUCTION"|"VOICE_ENHANCE","on":true|false}
        {"type":"smart_anc","on":true|false}   (app picks Light/Medium/Deep from room loudness)
        {"type":"custom_eq","gains":[g50,g250,g1k,g4k,g8k,g16k]}   (integers -6..6 dB, installed into the buds' own EQ)
        {"type":"battery"}
        {"type":"play","query":"<song, artist or playlist; omit to just resume>"}   (plays on Spotify / the music app)
        {"type":"pause"}  {"type":"next"}  {"type":"previous"}
        {"type":"sleep_timer","minutes":<0-480>}  (fades music out then pauses; 0 cancels)
        {"type":"info","kind":"time|date|song"}  {"type":"remember","text":"..."}  {"type":"recall"}  {"type":"remind","minutes":<1-720>,"msg":"..."}
        {"type":"skill","id":"mute|maxvol|phonebat|camera|btset|wifiset|alarms|coin|dice|rand|joke|repeat|listened|morning|night|focus|gym|help"}
        {"type":"find_buds"}  (rings the buds; only works if neither bud is in an ear)
        {"type":"open_app","name":"<app name>"}  {"type":"volume","how":"up|down|mute|0-100"}  {"type":"torch","on":true|false}  {"type":"timer","minutes":<1-720>}
        {"type":"call","who":"<contact name>"}   (calls a saved contact by name)
        {"type":"navigate","dest":"<place or address>"}   (starts Google Maps navigation)
        {"type":"map_search","query":"<e.g. petrol pump near me>"}   (opens Maps search)
        Use phone actions only when the user clearly asks for them ("play", "take me to", "find a cafe nearby").
        Facts: ANC levels are Light < Medium < Deep; Deep is the firmware maximum, nothing in software goes beyond it. Weak ANC is
        almost always ear-tip seal: try the fit test and a bigger tip. ANC hiss is normal on budget buds in a silent room; Medium or
        Light reduces it. The buds' codec here is SBC. Mic quality in calls depends on the phone's call processing.
        Safety: never suggest ANC for cycling, riding or crossing roads (use "aware"). You cannot diagnose hearing problems.
        Answer in the user's language.
    """.trimIndent()

    /** history: (fromUser, text) pairs, oldest first. */
    suspend fun ask(user: String, budsSummary: String, history: List<Pair<Boolean, String>>): AssistantReply = withContext(Dispatchers.IO) {
        val slots = listOf(prefs.primaryKey, prefs.backupKey).mapIndexed { i, k -> i to k }.filter { it.second.isNotBlank() }
        require(slots.isNotEmpty()) { "No Gemini key saved" }
        val memo = if (prefs.useMemory && prefs.memory.isNotEmpty()) "\nThings the user asked you to remember: " + prefs.memory.joinToString("; ") else ""
        val contents = JSONArray()
        history.takeLast(8).forEach { (me, t) -> contents.put(JSONObject().put("role", if (me) "user" else "model").put("parts", JSONArray().put(JSONObject().put("text", t)))) }
        contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "Buds now: $budsSummary$memo\nUser: $user"))))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0.5).put("thinkingConfig", FAST))
        var last: Exception? = null
        for ((slot, key) in slots) {
            try {
                if (prefs.model.isBlank()) prefs.model = pick(listModels(key)) ?: "gemini-flash-latest"
                val out = try { post(key, prefs.model, body) } catch (e: HttpError) {
                    if (e.code != 404) throw e
                    prefs.model = pick(listModels(key)) ?: throw e      // model retired: pick the current one and retry once
                    post(key, prefs.model, body)
                }
                prefs.countUse(slot, true)
                return@withContext parseReply(out, if (slot == 0) "Gemini" else "Gemini · backup key")
            } catch (e: HttpError) {
                prefs.countUse(slot, false, e.code); last = e
                if (e.code == 429) throw e                // quota: report it, don't switch keys to get around it
                if (e.code !in setOf(400, 401, 403, 500, 502, 503, 504)) throw e
            } catch (e: java.io.IOException) { prefs.countUse(slot, false); last = e }
        }
        throw last ?: IllegalStateException("Gemini failed")
    }
}

suspend fun BudsEngine.run(ctx: Context, a: BudAction): String = when (a) {
    is BudAction.Noise -> if (setNoise(a.mode)) "${a.mode.label} on" else state.value.message
    is BudAction.ApplyVibe -> if (applyVibe(a.vibe)) "${a.vibe.label} vibe on" else state.value.message
    is BudAction.Eq -> if (selectEq(a.preset.id)) "${a.preset.label} EQ" else state.value.message
    is BudAction.Toggle -> if (setSwitch(a.sw, a.on)) "${a.sw.label} ${if (a.on) "on" else "off"}" else state.value.message
    is BudAction.SmartAnc -> { AutoPrefs.update(ctx) { it.copy(smartAnc = a.on) }; "Smart ANC ${if (a.on) "on" else "off"}" }
    is BudAction.CustomEq -> if (installOwnEq("Sammy AI", a.gains)) "Installed your EQ" else state.value.message
    is BudAction.Play -> if (a.query != null && Alias.note(ctx, a.query).let { false }) "" else if (a.query == null && Media.isPlaying(ctx)) "Already playing."
    else if (SpotifyApi.connected.value || SecureStore.get(ctx, "spotify_refresh").isNotEmpty()) Media.playQuery(ctx, a.query).let { r -> if (a.query == null && !r.startsWith("Playing")) { Media.play(ctx); "Playing." } else r }
        else { if (a.query == null) Media.play(ctx); if (a.query == null) "Playing" else "Connect Spotify in Settings so I can play ${a.query}." }
    BudAction.Pause -> { if (!SpotifyApi.control(ctx, "pause")) Media.pause(ctx); "Paused" }
    BudAction.Next -> { if (!SpotifyApi.control(ctx, "next")) Media.next(ctx); "Next song" }
    BudAction.Prev -> { if (!SpotifyApi.control(ctx, "previous")) Media.previous(ctx); "Previous song" }
    is BudAction.Call -> Contacts.call(ctx, a.who)
    is BudAction.OpenApp -> PhoneActions.open(ctx, a.name)
    is BudAction.Sleep -> PhoneActions.sleepTimer(ctx, a.minutes)
    is BudAction.Skill -> Skills.run(ctx, a.id, a.arg, this)
    is BudAction.Info -> PhoneActions.info(ctx, a.kind)
    is BudAction.Remember -> PhoneActions.remember(ctx, a.text)
    BudAction.Recall -> PhoneActions.recall(ctx)
    is BudAction.Remind -> PhoneActions.remind(ctx, a.minutes, a.msg)
    is BudAction.StopRing -> { ringBuds(false); "Stopped." }
    is BudAction.FindBuds -> {
        val w = state.value.wear?.value ?: emptyMap()
        if (state.value.link != Link.CONNECTED) "The buds aren't connected."
        else if (w.values.any { it == ai.sammybuds.protocol.WearState.IN_EAR }) "A bud is in your ear, so I won't ring it. Take them out first."
        else { ringBuds(true); "Ringing your buds. Say stop ringing to end it." }
    }
    is BudAction.Volume -> PhoneActions.volume(ctx, a.how)
    is BudAction.Torch -> PhoneActions.torch(ctx, a.on)
    is BudAction.Timer -> PhoneActions.timer(ctx, a.minutes)
    is BudAction.Navigate -> { Media.navigate(ctx, a.dest); "Navigating to ${a.dest}" }
    is BudAction.MapSearch -> { Media.mapSearch(ctx, a.query); "Maps: ${a.query}" }
    BudAction.Battery -> {
        refreshBattery()
        val b = state.value.battery?.value
        "Left ${b?.left?.percent?.let { "$it%" } ?: "unknown"}, right ${b?.right?.percent?.let { "$it%" } ?: "unknown"}"
    }
}

fun BudsState.summary() = if (link != Link.CONNECTED) "not connected" else
    "noise=${noise?.value?.let { NoiseMode.of(it)?.label }}, eq=${eq?.value?.let { EqPreset.of(it)?.label ?: "custom" }}, " +
    "switches=${switches?.value?.filterKeys { k -> Vibe.MANAGED.any { it.id == k } }?.map { (k, v) -> "${Switch.of(k)?.name}=$v" }}, " +
    "battery L=${battery?.value?.left?.percent} R=${battery?.value?.right?.percent}"

/** Which output the user will hear replies on. */
fun currentOutput(ctx: Context): String {
    val am = ctx.getSystemService(AudioManager::class.java)
    val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    return outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
        ?.let { "Buds (${it.productName})" } ?: "Phone speaker"
}

/** Text-to-speech; [stop] interrupts. */
class Voice(private val ctxx: Context) {
    private val ctx = ctxx
    private val human by lazy { if (HumanVoice.available(ctxx)) HumanVoice(ctxx) else null }
    private var ready = false
    private var tts: TextToSpeech = TextToSpeech(ctx.applicationContext) { st ->
        ready = st == TextToSpeech.SUCCESS
        if (ready) runCatching {
            // Pick the most natural installed voice: highest quality, installed on the phone (fast, offline), English, Indian or US first.
            val pick = tts.voices.orEmpty().filter { it.locale.language == "en" && !it.features.orEmpty().contains("notInstalled") }
                .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired }
                    .thenByDescending { if (it.locale.country == "IN") 2 else if (it.locale.country == "US") 1 else 0 }).firstOrNull()
            if (pick != null) tts.voice = pick
            tts.setSpeechRate(1.1f); tts.setPitch(1.0f)
        }
    }
    fun say(text: String, locale: Locale = Locale.getDefault()): Boolean {
        android.util.Log.i("HumanVoice", "say: human=${human != null} avail=${HumanVoice.available(ctxx)} dir=${HumanVoice.dir(ctxx)}")
        human?.let { it.say(text.replace(Regex("[*_`#]"), "")); return true }
        if (!ready) return false
        val ok = true
        tts.speak(text.replace(Regex("[*_`#]"), ""), TextToSpeech.QUEUE_FLUSH, null, "sammy")
        return ok
    }
    fun stop() { human?.stop(); if (ready) tts.stop() }
    val speaking get() = human?.speaking ?: (ready && tts.isSpeaking)
    fun shutdown() = tts.shutdown()
}
