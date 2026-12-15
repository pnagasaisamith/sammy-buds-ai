package ai.sammybuds.app

import ai.sammybuds.protocol.Gesture
import ai.sammybuds.protocol.GestureFn
import ai.sammybuds.protocol.HoldCycle
import ai.sammybuds.protocol.WearState
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.animation.togetherWith
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun BudsScreen() {
    val s by budsState()
    Reveal(0) { ScreenHeader("Buds") }
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    Reveal(1) { Segments(listOf("Touch", "Fit & find", "Auto"), page, height = 52.dp) { page = it } }
    androidx.compose.animation.AnimatedContent(page, label = "budspage",
        transitionSpec = { (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)) + androidx.compose.animation.slideInVertically { it / 12 })
            .togetherWith(androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))) }) { p ->
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (p) { 0 -> TouchBlock(s); 1 -> { FitBlock(s); FindBlock(s) }; else -> Routines() }
        }
    }
}

@Composable
private fun FitBlock(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val w = s.wear?.value ?: emptyMap()
    val both = w["left"] == WearState.IN_EAR && w["right"] == WearState.IN_EAR
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(s.lastFit) { if (s.lastFit != null) running = false }
    // Re-read in-ear state every 4 s while not both in (stops once both are in)
    LaunchedEffect(both, s.link) { while (!both && s.link == Link.CONNECTED) { ctx.engine.refreshWear(); delay(4000) } }
    val pulse by rememberInfiniteTransition(label = "fit").animateFloat(1f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
    Block(eyebrow = "Ear-tip fit", accent = if (both) Volt else null,
        info = "A leaky seal lets low noise in and weakens bass, so the right tip size is the biggest free ANC upgrade.\nThe buds play a short tone and listen for leaks. Stay quiet for a few seconds.\nIf a side isn't Good: try the next tip size up, push gently and twist back, then test again.") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("left" to (s.lastFit?.left), "right" to (s.lastFit?.right)).forEach { (side, res) ->
                val inEar = w[side] == WearState.IN_EAR
                val c by animateColorAsState(when { res == "Good" -> Volt; res != null -> Ember; inEar -> Hi; else -> Lo }, label = "fitc")
                Column(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(Panel2).padding(16.dp)) {
                    Text(side, color = Lo, style = Type.label)
                    Text((res ?: if (inEar) "In ear" else "Not in"), color = c, style = Type.display.copy(fontSize = 34.sp, lineHeight = 34.sp),
                        modifier = Modifier.graphicsLayer { if (running) { scaleX = pulse; scaleY = pulse } })
                }
            }
        }
        Action(when { running -> "Listening…"; both -> "Test fit"; else -> "Put both buds in" }, Modifier.fillMaxWidth(),
            enabled = both && !running && s.link == Link.CONNECTED && !s.busy) {
            running = true; scope.launch { if (!ctx.engine.startFitTest()) running = false; delay(20_000); running = false }
        }
    }
}

@Composable
private fun FindBlock(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    val wave by rememberInfiniteTransition(label = "ring").animateFloat(0.9f, 1.15f, infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "w")
    Block(eyebrow = "Find my buds", accent = if (s.ringing) Ember else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.graphicsLayer { if (s.ringing) { scaleX = wave; scaleY = wave } }) {
                IconBadge(Icons.Rounded.NotificationsActive, if (s.ringing) Ink else Ember, if (s.ringing) Ember else Ember.copy(alpha = 0.14f), 56.dp)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(if (s.ringing) "Ringing" else "Play a loud tone", color = Hi, style = Type.title)
                Text("Buds must be connected and out of the case", color = Lo, style = Type.small)
            }
        }
        if (s.ringing) Action("Stop", Modifier.fillMaxWidth(), color = Ember) { scope.launch { ctx.engine.ringBuds(false) } }
        else Action("Ring", Modifier.fillMaxWidth(), enabled = s.link == Link.CONNECTED && !s.busy, color = Ember) { confirm = true }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, containerColor = Panel, title = { Text("Buds out of your ears?") },
        text = { Text("The tone is very loud.") },
        confirmButton = { TextButton(onClick = { confirm = false; scope.launch { ctx.engine.ringBuds(true) } }) { Text("Ring", color = Ember) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", color = Hi) } })
}

@Composable
private fun TouchBlock(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled = s.link == Link.CONNECTED
    val w = s.wear?.value ?: emptyMap()
    val b = s.battery?.value
    if (s.gestures.isEmpty()) Block { Body("Connect to read your controls.", Lo) }
    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("Left", "Right").forEach { side ->
            val inEar = w[side.lowercase()] == WearState.IN_EAR
            val pct = if (side == "Left") b?.left?.percent else b?.right?.percent
            val c = if (inEar) Volt else Mid
            Column(Modifier.weight(1f).glass(RoundedCornerShape(28.dp))
                .drawBehind { drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(c.copy(alpha = 0.22f), androidx.compose.ui.graphics.Color.Transparent), androidx.compose.ui.geometry.Offset(if (side == "Left") 0f else size.width, 0f), size.width), size.width, androidx.compose.ui.geometry.Offset(if (side == "Left") 0f else size.width, 0f)) }
                .padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(side, color = Hi, style = Type.headline, modifier = Modifier.weight(1f))
                    Text(pct?.let { "$it%" } ?: "–", color = c, style = Type.small)
                }
                s.gestures.filter { it.bud.equals(side, true) }.forEach { g -> GestureCell(g, enabled) }
            }
        }
    }
    Block(eyebrow = "Hold cycles") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HoldCycle.entries.forEach { c -> Chip(c.label, s.holdCycle == c.mask, enabled = enabled) { scope.launch { ctx.engine.setHoldCycle(c) } } }
        }
    }
}

@Composable
private fun GestureCell(g: Gesture, enabled: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val options = GestureFn.ALLOWED[g.act] ?: emptyList()
    Box {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel2).press(enabled && options.isNotEmpty()) { open = true }.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(g.action, color = Lo, style = Type.label)
            Text(GestureFn.LABELS[g.fn] ?: g.function, color = Volt, style = Type.small.copy(fontSize = 14.sp), maxLines = 1)
        }
        DropdownMenu(open, { open = false }, containerColor = Panel2) {
            options.forEach { fn ->
                DropdownMenuItem({ Text(GestureFn.LABELS[fn] ?: "0x%02X".format(fn), color = if (fn == g.fn) Volt else Hi) },
                    { open = false; if (fn != g.fn) scope.launch { ctx.engine.setGesture(g.side, g.act, fn) } },
                    trailingIcon = { if (fn == g.fn) Icon(Icons.Rounded.CheckCircle, null, tint = Volt) })
            }
        }
    }
}
/** Calls, walking and night rules. Times and Smart ANC sensitivity live in Settings. */
@Composable
private fun Routines() {
    val ctx = LocalContext.current
    val cfg by AutoPrefs.cfg.collectAsStateWithLifecycle()
    val st by Auto.status.collectAsStateWithLifecycle()
    var pendingWalk by remember { mutableStateOf(false) }
    fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val req = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (pendingWalk && (Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACTIVITY_RECOGNITION))) AutoPrefs.update(ctx) { it.copy(walking = true) }
        pendingWalk = false
    }
    fun ask(vararg p: String) = req.launch((p.toList() + if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()).toTypedArray())
    Section("Routines")
    Block(accent = if (st.running) Volt else null,
        info = "Sammy runs quietly in the background, changes the buds only when something changes, and puts your settings back afterwards.\nCalls: Aware + voice boost + wind shield during phone and WhatsApp calls.\nWalking: the step sensor switches to Aware so you hear traffic. Never rely on earbuds for road awareness; on a bike or scooter wear one bud or none.\nNight: a calm scene overnight. Pick the times in Settings.\nWhen rules overlap: call › walking › night › Smart ANC.") {
        ToggleRow("Calls", if (st.inCall) "In a call now" else null, cfg.calls, icon = Icons.Rounded.Call) { on ->
            AutoPrefs.update(ctx) { it.copy(calls = on) }
            if (on && Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) ask()
        }
        ToggleRow("Music on put-in", "Starts your music when you put the buds in", cfg.playIn, icon = Icons.Rounded.PlayCircle) { on -> AutoPrefs.update(ctx) { it.copy(playIn = on) } }
        ToggleRow("Say who's calling", "Reads the caller's name out", cfg.announce, icon = Icons.Rounded.Call) { on -> AutoPrefs.update(ctx) { it.copy(announce = on) } }
        ToggleRow("EQ follows the app", "Clear Vocals for video, Clear Bass for music", cfg.autoEq, icon = Icons.Rounded.PlayCircle) { on -> AutoPrefs.update(ctx) { it.copy(autoEq = on) } }
        ToggleRow("Sammy talks", "Says a short line when it starts music for you", cfg.talk, icon = Icons.Rounded.RecordVoiceOver) { on -> AutoPrefs.update(ctx) { it.copy(talk = on) } }
        ToggleRow("Aware when walking", if (st.walking) "Walking now" else null, cfg.walking, icon = Icons.Rounded.DirectionsWalk) { on ->
            if (on && Build.VERSION.SDK_INT >= 29 && !granted(Manifest.permission.ACTIVITY_RECOGNITION)) { pendingWalk = true; ask(Manifest.permission.ACTIVITY_RECOGNITION) }
            else AutoPrefs.update(ctx) { it.copy(walking = on) }
        }
        ToggleRow("Night", "%02d:00 – %02d:00 · %s".format(cfg.nightStart, cfg.nightEnd, cfg.nightVibe.label), cfg.night, icon = Icons.Rounded.Bedtime) { on ->
            AutoPrefs.update(ctx) { it.copy(night = on) }
        }
    }
    val tl by Auto.timeline.collectAsStateWithLifecycle()
    if (tl.isNotEmpty()) Block(eyebrow = "Latest") {
        tl.take(4).forEach { (t, m) ->
            Row { Text(timeAgo(t), Modifier.width(76.dp), color = Lo, style = Type.small); Text(m, color = Hi, style = Type.small) }
        }
    }
}
