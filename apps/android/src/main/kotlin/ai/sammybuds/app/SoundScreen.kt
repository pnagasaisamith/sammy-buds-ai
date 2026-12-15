package ai.sammybuds.app

import ai.sammybuds.protocol.CustomEq
import ai.sammybuds.protocol.EqPreset
import ai.sammybuds.protocol.Switch
import ai.sammybuds.protocol.T310
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.togetherWith
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val BAND_NAMES = listOf("Sub", "Bass", "Body", "Vocal", "Detail", "Air")

@Composable
internal fun SoundScreen() {
    val s by budsState()
    Reveal(0) { ScreenHeader("Sound") }
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    Reveal(1) { Segments(listOf("Tune", "Effects", "Create"), page, height = 52.dp) { page = it } }
    androidx.compose.animation.AnimatedContent(page, label = "soundpage",
        transitionSpec = { (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)) + androidx.compose.animation.slideInVertically { it / 12 })
            .togetherWith(androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))) }) { p ->
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (p) { 0 -> { OnBudsEq(s); DynamicSound(s) }; 1 -> { Effects(s); FocusBlock() }; else -> SoundId(s) }
        }
    }
}

@Composable
private fun OnBudsEq(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled = s.link == Link.CONNECTED
    var toDelete by remember { mutableStateOf<CustomEq?>(null) }
    val activeCustom = s.customEqs.firstOrNull { it.id == s.eq?.value }
    val shownName = EqPreset.entries.firstOrNull { it.id == s.eq?.value }?.label ?: activeCustom?.name ?: "—"
    Block(eyebrow = "EQ on the buds", info = "This EQ lives inside the earbuds, so it applies to every app: music, video and calls.\nThe T310 holds ${T310.MAX_CUSTOM_EQ} custom profiles. Tap × on a profile to free its slot.") {
        EqHero(when {
            shownName.contains("Bass Boost", true) -> listOf(6f, 4f, 0f, 0f, 1f)
            shownName.contains("Vocal", true) -> listOf(-1f, 0f, 4f, 5f, 2f)
            shownName.contains("Clear Bass", true) -> listOf(4f, 2f, 0f, 1f, 2f)
            activeCustom != null -> activeCustom.bands.map { it.second.toFloat() }.let { l -> if (l.size >= 5) l.take(5) else List(5) { 0f } }
            else -> listOf(0f, 0f, 0f, 0f, 0f)
        })
        Rolling(shownName, Type.display, Volt)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EqPreset.entries.forEach { p -> Chip(p.label, s.eq?.value == p.id, enabled = enabled) { scope.launch { ctx.engine.selectEq(p.id) } } }
        }
        s.customEqs.forEach { p ->
            val on = s.eq?.value == p.id
            val bg by animateColorAsState(if (on) Volt.copy(alpha = 0.14f) else Panel2, label = "ceq")
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(18.dp)).background(bg)
                .press(enabled && !on) { scope.launch { ctx.engine.selectEq(p.id) } }.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Curve(p.bands.map { it.second }.toIntArray(), Modifier.size(64.dp, 30.dp))
                Spacer(Modifier.width(14.dp))
                Text(p.name, Modifier.weight(1f), color = if (on) Volt else Hi, style = Type.title)
                Box(Modifier.size(48.dp).press(enabled) { toDelete = p }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, "Delete ${p.name}", tint = Lo, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
    toDelete?.let { p ->
        AlertDialog(onDismissRequest = { toDelete = null }, containerColor = Panel, title = { Text("Delete \"${p.name}\"?") },
            text = { Text("Frees a slot on the buds.") },
            confirmButton = { TextButton(onClick = { toDelete = null; scope.launch { ctx.engine.deleteCustomEq(p) } }) { Text("Delete", color = Ember) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Keep", color = Hi) } })
    }
}

/** The active EQ drawn as a smooth curve that morphs when you change preset, with a light sweeping across it. */
@Composable
private fun EqHero(values: List<Float>) {
    val a = values.mapIndexed { i, v -> androidx.compose.animation.core.animateFloatAsState(v, androidx.compose.animation.core.tween(800, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "eq$i").value }
    val sweep by androidx.compose.animation.core.rememberInfiniteTransition(label = "sw").animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(3200, easing = androidx.compose.animation.core.LinearEasing)), label = "s")
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val n = a.size; val w = size.width; val h = size.height
        fun y(v: Float) = h * (0.5f - (v.coerceIn(-8f, 8f) / 8f) * 0.38f)
        val path = androidx.compose.ui.graphics.Path()
        path.moveTo(0f, y(a[0]))
        for (i in 1 until n) { val x0 = w * (i - 1) / (n - 1); val x1 = w * i / (n - 1); val mx = (x0 + x1) / 2
            path.cubicTo(mx, y(a[i - 1]), mx, y(a[i]), x1, y(a[i])) }
        val fill = androidx.compose.ui.graphics.Path().apply { addPath(path); lineTo(w, h); lineTo(0f, h); close() }
        drawPath(fill, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Volt.copy(alpha = 0.35f), Color.Transparent)))
        drawLine(Color(0x22FFFFFF), androidx.compose.ui.geometry.Offset(0f, h / 2), androidx.compose.ui.geometry.Offset(w, h / 2), strokeWidth = 1.dp.toPx())
        drawPath(path, Volt, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        val sx = w * sweep
        drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.14f), Color.Transparent), startX = sx - w * 0.15f, endX = sx + w * 0.15f))
    }
}

/** The T310's hidden three-band dynamic sound (0x041B), read back from the buds after every change. */
@Composable
private fun DynamicSound(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    if (s.dynamicBands.isEmpty()) return
    val enabled = s.link == Link.CONNECTED
    Block(eyebrow = "Dynamic sound", accent = if (s.dynamicBands.values.any { it != 0 }) Volt else null,
        info = "A three-band tone control built into the T310's firmware. realme Link reads it but hides it on this model.\nEvery change is written to the buds and read back; the value shown is what the buds report.\nIt may only be audible while Dynamic bass is on.") {
        Row(Modifier.fillMaxWidth().height(200.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(1 to "Low", 2 to "Mid", 3 to "High").forEach { (band, name) ->
                val v = s.dynamicBands[band] ?: 0
                BandFader(name, v, enabled, Modifier.weight(1f)) { nv -> scope.launch { ctx.engine.setDynamicBand(band, nv) } }
            }
        }
        if (s.dynamicBands.values.any { it != 0 }) Ghost("Reset to 0", enabled = enabled) {
            scope.launch { (1..3).forEach { b -> if ((s.dynamicBands[b] ?: 0) != 0) ctx.engine.setDynamicBand(b, 0) } }
        }
    }
}

/** Tall fader −5..+5 with big tap targets above and below. */
@Composable
private fun BandFader(name: String, value: Int, enabled: Boolean, modifier: Modifier, set: (Int) -> Unit) {
    val f by animateFloatAsState((value + 5) / 10f, springFast(), label = "fader")
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(Panel2), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(44.dp).press(enabled && value < 5) { set(value + 1) }, contentAlignment = Alignment.Center) {
            Text("+", color = if (enabled) Hi else Lo, style = Type.headline)
        }
        Box(Modifier.weight(1f).width(14.dp).clip(CircleShape).background(Line), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(f.coerceAtLeast(0.04f)).clip(CircleShape).background(if (value == 0) Mid else Volt))
        }
        Rolling((if (value > 0) "+" else "") + value, Type.headline, if (value == 0) Mid else Volt, Modifier.padding(top = 6.dp))
        Text(name, color = Lo, style = Type.label)
        Box(Modifier.fillMaxWidth().height(44.dp).press(enabled && value > -5) { set(value - 1) }, contentAlignment = Alignment.Center) {
            Text("−", color = if (enabled) Hi else Lo, style = Type.headline)
        }
    }
}

@Composable
private fun Effects(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled = s.link == Link.CONNECTED
    val items = listOf(
        Triple(Switch.DYNAMIC_BASS, "Dynamic bass", Icons.Rounded.Speaker), Triple(Switch.SPATIAL_3D, "3D audio", Icons.Rounded.SurroundSound),
        Triple(Switch.GAME_MODE, "Game mode", Icons.Rounded.SportsEsports), Triple(Switch.WIND_REDUCTION, "Wind shield", Icons.Rounded.Air),
        Triple(Switch.VOICE_ENHANCE, "Voice boost", Icons.Rounded.RecordVoiceOver),
    )
    Section("Effects")
    items.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { (sw, label, icon) ->
                val on = s.switches?.value?.get(sw.id) == true
                Column(Modifier.weight(1f).height(112.dp).glassOn(RoundedCornerShape(24.dp), on)
                    .press(enabled && s.switches?.value?.get(sw.id) != null, HapticFeedbackType.LongPress) { scope.launch { ctx.engine.setSwitch(sw, !on) } }
                    .padding(16.dp)) {
                    Icon(icon, null, tint = if (on) Hi else Mid, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.weight(1f))
                    Text(label, color = Hi, style = Type.title)
                    Text(if (on) "On" else "Off", color = if (on) Hi.copy(alpha = 0.8f) else Lo, style = Type.small)
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun SoundId(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { GroovePlayer() }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    var open by remember { mutableStateOf(false) }
    var gains by remember { mutableStateOf(IntArray(6)) }
    var playing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    fun push() { player.setGains(gains); player.setStudio(false, 0.0, 1.0, 0.0) }
    LaunchedEffect(Unit) { push() }
    Block(eyebrow = "Sound ID", title = "Tune by ear", accent = if (open) Volt else null,
        info = "Play the beat, nudge each band until it sounds right, then install it.\nIt uses the same six bands as the T310's own EQ, so what you hear here is what the buds play.\nIt takes one of the ${T310.MAX_CUSTOM_EQ} custom slots, named \"Sammy ID\".") {
        Curve(gains, Modifier.fillMaxWidth().height(80.dp), fill = true)
        if (!open) Action("Start", Modifier.fillMaxWidth()) { open = true }
        AnimatedVisibility(open) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Action(if (playing) "Stop beat" else "Play beat", Modifier.fillMaxWidth(), color = if (playing) Ember else Volt,
                    icon = if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow) { if (playing) player.stop() else player.start(); playing = !playing }
                Row(Modifier.fillMaxWidth().height(190.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BAND_NAMES.forEachIndexed { i, n ->
                        MiniFader(n, gains[i], Modifier.weight(1f)) { nv -> gains = gains.copyOf().also { it[i] = nv.coerceIn(-6, 6) }; push() }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Flat", gains.all { it == 0 }) { gains = IntArray(6); push() }
                    SoundPack.entries.forEach { p -> Chip(p.label.removePrefix("Sammy "), gains.contentEquals(p.gains)) { gains = p.gains.copyOf(); push() } }
                }
                val free = T310.MAX_CUSTOM_EQ - s.customEqs.count { it.name != "Sammy ID" }
                Action(if (s.customEqs.any { it.name == "Sammy ID" }) "Update on buds" else "Install on buds", Modifier.fillMaxWidth(),
                    enabled = s.link == Link.CONNECTED && !s.busy && free > 0) {
                    scope.launch { result = if (ctx.engine.installOwnEq("Sammy ID", gains)) "Installed. Every app now plays your curve." else ctx.engine.state.value.message }
                }
                if (free <= 0) Body("All slots used. Delete a profile above.", Ember, 13.sp)
                if (result.isNotEmpty()) Body(result, if (result.startsWith("Installed")) Volt else Ember, 13.sp)
            }
        }
    }
}

@Composable
private fun MiniFader(name: String, v: Int, modifier: Modifier, set: (Int) -> Unit) {
    val f by animateFloatAsState((v + 6) / 12f, springFast(), label = "mini")
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Panel2), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(40.dp).press { set(v + 1) }, contentAlignment = Alignment.Center) { Text("+", color = Hi, style = Type.title) }
        Box(Modifier.weight(1f).width(10.dp).clip(CircleShape).background(Line), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(f.coerceAtLeast(0.04f)).clip(CircleShape).background(if (v == 0) Mid else Volt))
        }
        Text((if (v > 0) "+" else "") + v, color = if (v == 0) Mid else Volt, style = Type.title, modifier = Modifier.padding(top = 4.dp))
        Text(name, color = Lo, style = Type.small.copy(fontSize = 12.sp), maxLines = 1)
        Box(Modifier.fillMaxWidth().height(40.dp).press { set(v - 1) }, contentAlignment = Alignment.Center) { Text("−", color = Hi, style = Type.title) }
    }
}

@Composable
internal fun Curve(g: IntArray, modifier: Modifier, fill: Boolean = false) {
    val anim = g.map { animateFloatAsState(it.toFloat(), springDefault(), label = "curve").value }
    Canvas(modifier) {
        val mid = size.height / 2
        drawLine(Line, Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
        if (anim.isEmpty()) return@Canvas
        val pts = anim.mapIndexed { i, v -> Offset(size.width * i / (anim.size - 1).coerceAtLeast(1), mid - v / 6f * (mid - 3.dp.toPx())) }
        val p = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) { val a = pts[i - 1]; val b = pts[i]; cubicTo((a.x + b.x) / 2, a.y, (a.x + b.x) / 2, b.y, b.x, b.y) }
        }
        if (fill) {
            val area = Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
            drawPath(area, Brush.verticalGradient(listOf(Volt.copy(alpha = 0.28f), Color.Transparent)), style = Fill)
        }
        drawPath(p, Volt, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun FocusBlock() {
    val fs = remember { FocusSounds() }
    DisposableEffect(Unit) { onDispose { fs.stop() } }
    var kind by remember { mutableStateOf(fs.kind) }
    var vol by remember { mutableStateOf(fs.volume) }
    var timer by remember { mutableStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    Block(eyebrow = "Focus & sleep", accent = if (playing) Ice else null, info = "Endless noise generated on the phone. Works offline.\nPair it with Deep noise cancelling for a quiet bubble.") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FocusSounds.Kind.entries.forEach { k -> Chip(k.label, kind == k, accent = Ice) { kind = k; fs.kind = k } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "∞", 15 to "15m", 30 to "30m", 60 to "1h").forEach { (m, l) -> Chip(l, timer == m, Modifier.weight(1f), accent = Ice) { timer = m } }
        }
        Slider(vol, { vol = it; fs.volume = it }, colors = SliderDefaults.colors(thumbColor = Ice, activeTrackColor = Ice, inactiveTrackColor = Panel2))
        Action(if (playing) "Stop" else "Play ${kind.label.lowercase()}", Modifier.fillMaxWidth(), color = if (playing) Ember else Ice,
            icon = if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow) { if (playing) fs.stop() else fs.start(timer); playing = !playing }
    }
}
