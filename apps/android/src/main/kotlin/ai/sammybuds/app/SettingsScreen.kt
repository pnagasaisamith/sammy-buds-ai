package ai.sammybuds.app

import ai.sammybuds.protocol.Switch
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsScreen(close: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { AssistantPrefs(ctx) }
    var rev by remember { mutableStateOf(0) }
    ScreenHeader("Settings", back = close)
    Section("Spotify")
    SpotifyBlock()
    Section("Gemini")
    key(rev) { GeminiBlock(prefs) { rev++ } }
    key(rev) { MemoryBlock(prefs) { rev++ } }
    Section("Automations")
    AutoSettings()
    Section("Tools")
    MicStudio()
    HistoryBlock()
    Section("Device")
    DeviceBlock()
    DiagnosticsBlock()
    Body("Sammy Buds AI · not affiliated with realme. Font: Roboto Flex (SIL Open Font License 1.1).", Lo, 13.sp, Modifier.padding(4.dp))
}

@Composable
private fun GeminiBlock(prefs: AssistantPrefs, changed: () -> Unit) {
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf(prefs.keys.isEmpty()) }
    var k1 by remember { mutableStateOf("") }
    var k2 by remember { mutableStateOf("") }
    val probes = remember { mutableStateMapOf<Int, ProbeResult?>() }
    var testing by remember { mutableStateOf<Int?>(null) }
    val has = listOf(prefs.primaryKey.isNotBlank(), prefs.backupKey.isNotBlank())
    val models = probes.values.filterNotNull().flatMap { it.models }.distinct().filter { it.startsWith("gemini") }.sorted()
    Block(accent = if (prefs.cloudOn && has.any { it }) Ice else null,
        info = "Keys are stored encrypted with the Android Keystore, sent only to Google and never logged.\nGet free keys at aistudio.google.com.\nThe backup key is used only if the primary fails for network, server or invalid-key reasons. If a key hits its quota, Sammy tells you instead of switching.\nFree-tier limits differ per model and project: a model being listed doesn't mean it's free.\nNothing is sent to Gemini unless you type or say it in Sammy. Replies from the cloud are marked with a cloud icon.") {
        ToggleRow("Cloud AI", if (prefs.cloudOn) "Chat uses Gemini" else "Everything stays on the phone", prefs.cloudOn, icon = Icons.Rounded.Cloud) { prefs.cloudOn = it; changed() }
        listOf(0, 1).forEach { slot ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (slot == 0) "Primary key" else "Backup key", color = Hi, style = Type.title)
                    val u = prefs.usage(slot)
                    val p = probes[slot]
                    Text(when {
                        !has[slot] -> "Not set"
                        p != null -> if (p.ok) "Working · ${p.latencyMs} ms" else p.message.take(60)
                        else -> "Saved · today ${u.optInt("ok")} ok, ${u.optInt("err")} errors"
                    }, color = when { p?.ok == true -> Volt; p != null -> Ember; else -> Lo }, style = Type.small)
                }
                if (has[slot]) Ghost(if (testing == slot) "Testing" else "Test", enabled = testing == null) {
                    testing = slot
                    scope.launch { probes[slot] = GeminiBrain.probe(if (slot == 0) prefs.primaryKey else prefs.backupKey); testing = null }
                }
            }
        }
        var menu by remember { mutableStateOf(false) }
        Box {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).background(Panel2).press { menu = true }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Model", Modifier.weight(1f), color = Mid, style = Type.body)
                Text(prefs.model.ifBlank { "Auto (fastest)" }, color = Hi, style = Type.title)
            }
            DropdownMenu(menu, { menu = false }, containerColor = Panel2) {
                DropdownMenuItem({ Text("Auto (fastest)") }, { menu = false; prefs.model = ""; changed() })
                (models.ifEmpty { listOfNotNull(prefs.model.ifBlank { null }) }).forEach { m -> DropdownMenuItem({ Text(m) }, { menu = false; prefs.model = m; changed() }) }
                if (models.isEmpty()) DropdownMenuItem({ Text("Test a key to list models", color = Lo) }, { menu = false })
            }
        }
        ToggleRow("Speak replies", null, prefs.speak, icon = Icons.Rounded.RecordVoiceOver) { prefs.speak = it; changed() }
        if (!edit) Ghost("Change keys") { edit = true }
        AnimatedVisibility(edit) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(k1, { k1 = it }, Modifier.fillMaxWidth(), label = { Text(if (has[0]) "New primary key" else "Primary key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), colors = fieldColors(), shape = RoundedCornerShape(16.dp))
                OutlinedTextField(k2, { k2 = it }, Modifier.fillMaxWidth(), label = { Text(if (has[1]) "New backup key" else "Backup key (optional)") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), colors = fieldColors(), shape = RoundedCornerShape(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Save") { if (k1.isNotBlank()) prefs.primaryKey = k1; if (k2.isNotBlank()) prefs.backupKey = k2; k1 = ""; k2 = ""; edit = false; probes.clear(); changed() }
                    if (has.any { it }) Ghost("Remove both", color = Ember) { prefs.primaryKey = ""; prefs.backupKey = ""; probes.clear(); changed() }
                }
            }
        }
    }
}

@Composable
private fun MemoryBlock(prefs: AssistantPrefs, changed: () -> Unit) {
    val mem = prefs.memory
    var add by remember { mutableStateOf("") }
    Block(info = "Short facts you want Sammy to know, like \"I ride a scooter to work\". They are sent with Gemini requests only while Memory is on.") {
        ToggleRow("Memory", "${mem.size} saved", prefs.useMemory, icon = Icons.Rounded.Psychology) { prefs.useMemory = it; changed() }
        mem.forEachIndexed { i, m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m, Modifier.weight(1f), color = Hi, style = Type.body)
                Box(Modifier.size(44.dp).press { prefs.memory = mem.filterIndexed { j, _ -> j != i }; changed() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, "Forget", tint = Lo, modifier = Modifier.size(18.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(add, { add = it }, Modifier.weight(1f), placeholder = { Text("Remember…", color = Lo) }, singleLine = true, colors = fieldColors(), shape = RoundedCornerShape(16.dp))
            Ghost("Add", enabled = add.isNotBlank()) { prefs.memory = mem + add.trim(); add = ""; changed() }
        }
    }
}

@Composable
private fun AutoSettings() {
    val ctx = LocalContext.current
    val cfg by AutoPrefs.cfg.collectAsStateWithLifecycle()
    Block(eyebrow = "Smart ANC sensitivity") {
        Row(verticalAlignment = Alignment.Bottom) {
            Rolling(if (cfg.sensitivity > 0) "+${cfg.sensitivity}" else "${cfg.sensitivity}", Type.display, Volt)
            Spacer(Modifier.width(12.dp))
            Text(when { cfg.sensitivity > 0 -> "goes Deep sooner"; cfg.sensitivity < 0 -> "stays lighter"; else -> "balanced" }, color = Mid, style = Type.body,
                modifier = Modifier.padding(bottom = 8.dp))
        }
        Slider(cfg.sensitivity.toFloat(), { v -> AutoPrefs.update(ctx) { it.copy(sensitivity = v.toInt()) } }, valueRange = -10f..10f, steps = 19,
            colors = SliderDefaults.colors(thumbColor = Volt, activeTrackColor = Volt, inactiveTrackColor = Panel2))
    }
    Block(eyebrow = "Night routine") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Vibe.FOCUS, Vibe.CHILL, Vibe.CINEMA).forEach { v -> Chip(v.label, cfg.nightVibe == v) { AutoPrefs.update(ctx) { it.copy(nightVibe = v) } } }
        }
        Eyebrow("From")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(21, 22, 23, 0).forEach { h -> Chip("%02d:00".format(h), cfg.nightStart == h, Modifier.weight(1f)) { AutoPrefs.update(ctx) { it.copy(nightStart = h) } } }
        }
        Eyebrow("Until")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5, 6, 7, 8).forEach { h -> Chip("%02d:00".format(h), cfg.nightEnd == h, Modifier.weight(1f)) { AutoPrefs.update(ctx) { it.copy(nightEnd = h) } } }
        }
    }
}

private val SCENES = listOf("Quiet room", "Fan", "Wind", "Traffic", "Cafe", "Vehicle")

@Composable
private fun MicStudio() {
    val ctx = LocalContext.current
    val lab = remember { MicLab() }
    val scope = rememberCoroutineScope()
    val takes = remember { mutableStateListOf<Take>() }
    var status by remember { mutableStateOf("") }
    var scene by remember { mutableStateOf(SCENES[0]) }
    var useBuds by remember { mutableStateOf(false) }
    var hasPerm by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val req = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPerm = it }
    val budsMic = remember { lab.budsMic(ctx) }
    Block(eyebrow = "Mic studio",
        info = "Record the same sentence raw and processed, in the same place, and compare.\nThe buds mic opens the call-audio link while recording, so music pauses for a few seconds. The T310 applies its own call processing on that link.\n\"Over noise\" compares your voice with the quietest 10% of the take: a rough guide, not an intelligibility score.\nProcessing here applies to Sammy's recordings only; calls in other apps use their own processing.\nRecordings stay on this phone.") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Phone mic", !useBuds, Modifier.weight(1f)) { useBuds = false }
            Chip("Buds mic", useBuds, Modifier.weight(1f), budsMic != null) { useBuds = true }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SCENES.forEach { sc -> Chip(sc, scene == sc, accent = Ice) { scene = sc } }
        }
        if (!hasPerm) Action("Allow microphone", Modifier.fillMaxWidth()) { req.launch(Manifest.permission.RECORD_AUDIO) }
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(false, true).forEach { processed ->
                Action(if (processed) "Processed" else "Raw", Modifier.weight(1f), enabled = status.isEmpty(), color = if (processed) Volt else Ice) {
                    scope.launch {
                        status = "Recording 5 s…"
                        val t = withContext(Dispatchers.IO) { runCatching { lab.record(ctx, 5, processed, useBuds, scene) } }
                        t.onSuccess { takes.add(0, it) }.onFailure { status = "Failed: ${it.message}"; delay(2500) }
                        status = ""
                    }
                }
            }
        }
        if (status.isNotEmpty()) Text(status, color = Volt, style = Type.title)
        takes.take(4).forEach { t ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel2).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t.label, color = Hi, style = Type.title)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Stat("Voice", "%.0f dB".format(t.rmsDb), Modifier.weight(1f))
                    Stat("Floor", "%.0f dB".format(t.noiseFloorDb), Modifier.weight(1f))
                    Stat("Over noise", "%.0f dB".format(t.snrEstimateDb), Modifier.weight(1f), if (t.snrEstimateDb >= 20) Volt else Hi)
                }
                if (t.clippedPct > 0.1) Text("Too loud: clipping", color = Ember, style = Type.small)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Ghost("Play") { lab.play(t) }
                    Ghost("Save WAV") { scope.launch { status = "Saved " + lab.exportWav(t, ctx.getExternalFilesDir(null) ?: ctx.filesDir).name; delay(2500); status = "" } }
                }
            }
        }
    }
}

@Composable
private fun HistoryBlock() {
    val ctx = LocalContext.current
    var locOn by remember { mutableStateOf(ctx.engine.history.locationEnabled) }
    var events by remember { mutableStateOf(ctx.engine.history.events()) }
    val locReq = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> locOn = r.values.any { it }; ctx.engine.history.locationEnabled = locOn }
    Block(info = "Saves the phone's last known location once when the buds connect or disconnect. Stored only on this phone. No tracking.") {
        ToggleRow("Where I left them", "Location on connect / disconnect", locOn, icon = Icons.Rounded.LocationOn) { on ->
            if (on) locReq.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            else { locOn = false; ctx.engine.history.locationEnabled = false }
        }
        events.take(4).forEach { e ->
            val where = if (e.has("lat")) "%.4f, %.4f".format(e.getDouble("lat"), e.getDouble("lon")) else "no location"
            Text("${e.getString("kind")} · ${timeAgo(e.getLong("t"))} · $where", color = Mid, style = Type.small)
        }
        if (events.isNotEmpty()) Ghost("Delete history", color = Ember) { ctx.engine.history.clear(); events = emptyList() }
    }
}

@Composable
private fun DeviceBlock() {
    val ctx = LocalContext.current
    val s by budsState()
    Block(eyebrow = s.deviceName ?: "realme Buds T310") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Model", s.productId ?: "–", Modifier.weight(1f)); Stat("Firmware", s.firmware ?: "–", Modifier.weight(1f)); Stat("Codec", s.codec ?: "–", Modifier.weight(1f))
        }
        Text("Dual connection: " + when (s.switches?.value?.get(Switch.DUAL_CONNECTION.id)) { true -> "on"; false -> "off"; null -> "–" } +
            (if (s.dual.isNotEmpty()) " · " + s.dual.joinToString { (if (it.thisHost) "this phone" else it.name) + if (it.connected) " (connected)" else "" } else ""),
            color = Mid, style = Type.small)
        Text(s.message, color = Lo, style = Type.small)
        if (s.link == Link.CONNECTED) Ghost("Disconnect") { ctx.engine.disconnect() } else Action("Connect") { ctx.engine.connect() }
    }
}

@Composable
private fun DiagnosticsBlock() {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Block(eyebrow = "Diagnostics") {
        if (!open) Ghost("Show protocol log") { open = true }
        else {
            ctx.engine.log.latencySummary().forEach { Text(it, color = Mid, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            ctx.engine.log.snapshot().take(30).forEach { Text(it, color = Lo, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
        }
    }
}
