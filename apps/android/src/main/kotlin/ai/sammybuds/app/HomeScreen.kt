package ai.sammybuds.app

import ai.sammybuds.dsp.AncPolicy
import ai.sammybuds.protocol.NoiseMode
import ai.sammybuds.protocol.WearState
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** The five noise stops, weakest to strongest. */
internal val STOPS = listOf(
    NoiseMode.OFF to "Off", NoiseMode.TRANSPARENCY to "Aware", NoiseMode.ANC_LIGHT to "Light", NoiseMode.ANC_MEDIUM to "Medium", NoiseMode.ANC to "Deep",
)
private val STOP_LINE = listOf("Nothing processed", "Hear the world", "Gentle cancelling", "Balanced cancelling", "Maximum silence")
internal fun stopColor(i: Int) = when { i <= 0 -> Mid; i == 1 -> Ice; else -> Volt }

@Composable
internal fun HomeScreen(go: (Tab) -> Unit) {
    val s by budsState()
    Reveal(0) { ScreenHeader("Sammy") }
    Reveal(1) { BudsHero(s) }
    Reveal(2) { NowPlayingCard() }
    Reveal(3) { StatusSquares(s) }
    Reveal(4) { NoiseControl(s) }
    Reveal(5) { Scenes(s) }
    Reveal(6) { QuickTiles(s, go) }
    AnimatedVisibility(s.message.contains("failed")) { Body(s.message, Ember, 13.sp, Modifier.padding(horizontal = 4.dp)) }
}

/** A soft colour blob that orbits slowly inside a card, plus (optionally) a light that travels around its border. */
@Composable
private fun Modifier.aura(color: Color, ring: Boolean = false, ms: Int = 9000, corner: Float = 28f): Modifier {
    val t by rememberInfiniteTransition(label = "aura").animateFloat(0f, 360f, infiniteRepeatable(tween(ms, easing = LinearEasing)), label = "a")
    return this.drawBehind {
        val r = Math.toRadians(t.toDouble())
        val c = Offset(size.width * (0.5f + 0.38f * kotlin.math.cos(r).toFloat()), size.height * (0.5f + 0.38f * kotlin.math.sin(r * 1.3).toFloat()))
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.30f), Color.Transparent), c, size.minDimension * 0.75f), size.minDimension * 0.75f, c)
        if (ring) rotate(t, Offset(size.width / 2, size.height / 2)) {
            drawRoundRect(Brush.sweepGradient(listOf(Color.Transparent, Color.Transparent, color.copy(alpha = 0.95f), Color.Transparent), Offset(size.width / 2, size.height / 2)),
                cornerRadius = CornerRadius(corner.dp.toPx()), style = Stroke(2.dp.toPx()))
        }
    }
}

/** Live picture of the buds: glow when in an ear, rings show battery, the field behind shows what ANC is doing. */
@Composable
private fun BudsHero(s: BudsState) {
    val ctx = LocalContext.current
    val live = s.link == Link.CONNECTED
    val b = s.battery?.value
    val w = s.wear?.value ?: emptyMap()
    val idx = STOPS.indexOfFirst { it.first.wire == s.noise?.value }
    val tint by animateColorAsState(if (live) stopColor(idx) else Lo, tween(500), label = "tint")
    val dim by animateFloatAsState(if (live) 1f else 0.35f, tween(500), label = "dim")
    val inf = rememberInfiniteTransition(label = "field")
    val phase by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(if (idx >= 4) 1800 else if (idx >= 2) 2600 else 3600, easing = LinearEasing)), label = "p")
    fun battColor(p: Int?) = if (p == null) Lo else if (p >= 60) Volt else if (p >= 30) Color(0xFFFFB020) else Ember
    val lc by animateColorAsState(battColor(b?.left?.percent), tween(800), label = "lc")
    val rc by animateColorAsState(battColor(b?.right?.percent), tween(800), label = "rc")
    val lp = (b?.left?.percent ?: 0) / 100f
    val rp = (b?.right?.percent ?: 0) / 100f
    Box(Modifier.fillMaxWidth().height(304.dp).glass(RoundedCornerShape(36.dp)).background(Brush.verticalGradient(listOf(Color(0x22000000), Color(0x99000000))))) {
        // static dot grid: drawn once into its own layer, so it costs nothing per frame
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val step = 22.dp.toPx()
            var gy = step / 2
            while (gy < size.height) { var gx = step / 2; while (gx < size.width) {
                val d = kotlin.math.hypot(gx - size.width / 2, gy - size.height * 0.4f) / size.width
                val a = 0.07f * (1f - d * 1.6f)
                if (a > 0f) drawCircle(Color.White.copy(alpha = a), 1.1.dp.toPx(), Offset(gx, gy)); gx += step }; gy += step }
        }
        // each side glows in the colour of its own battery, bigger when fuller
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val rl = size.width * (0.35f + 0.35f * lp); val rr = size.width * (0.35f + 0.35f * rp)
            drawCircle(Brush.radialGradient(listOf(lc.copy(alpha = 0.34f * dim), Color.Transparent), Offset(size.width * 0.12f, size.height), rl), rl, Offset(size.width * 0.12f, size.height))
            drawCircle(Brush.radialGradient(listOf(rc.copy(alpha = 0.34f * dim), Color.Transparent), Offset(size.width * 0.88f, size.height), rr), rr, Offset(size.width * 0.88f, size.height))
        }
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height * 0.36f)
            val sx = size.width * (phase * 1.6f - 0.3f)
            drawRect(Brush.linearGradient(listOf(Color.Transparent, tint.copy(alpha = 0.10f * dim), Color.Transparent), Offset(sx - size.width * 0.25f, 0f), Offset(sx + size.width * 0.25f, size.height)))
            // studio spotlight from above
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.10f * dim), Color.Transparent), Offset(size.width / 2, 0f), size.width * 0.9f), size.width * 0.9f, Offset(size.width / 2, 0f))
            drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.14f * dim), Color.Transparent), c, size.width * 0.6f), size.width, c)
            // drifting motes that rise (faster when ANC is stronger)
            if (live) for (i in 0 until 16) {
                val q = (phase * (1 + i % 3) + i * 0.0625f) % 1f
                val x = size.width * (((i * 0.6180339f) % 1f) * 0.9f + 0.05f) + kotlin.math.sin((q + i) * 6.28f) * 10.dp.toPx()
                drawCircle(tint.copy(alpha = 0.35f * dim * kotlin.math.sin(q * 3.1416f)), (1.2f + (i % 3)).dp.toPx(), Offset(x, size.height * (1f - q)))
            }
            // ANC: rings collapse into silence. Aware: rings flow out. Off: still.
            val rings = if (!live || idx <= 0) 0 else idx + 1
            for (i in 0 until rings) {
                val t = (phase + i.toFloat() / rings) % 1f
                val f = if (idx >= 2) 1f - t else t
                drawCircle(tint.copy(alpha = 0.18f * (1f - kotlin.math.abs(f - 0.5f) * 2f).coerceAtLeast(0f) + 0.02f), size.width * (0.2f + 0.5f * f), c,
                    style = Stroke(1.5.dp.toPx()))
            }
        }
        if (live) Row(Modifier.align(Alignment.TopStart).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("realme Buds T310", color = Hi, style = Type.title)
                Text((if (idx >= 0) STOPS[idx].second + " mode" else "Reading…") + " · " + when {
                    w["left"] == WearState.IN_EAR && w["right"] == WearState.IN_EAR -> "both in"
                    w["left"] == WearState.IN_EAR || w["right"] == WearState.IN_EAR -> "one in"
                    else -> "out" }, color = tint, style = Type.small)
            }
        }
        Buds3D(Modifier.fillMaxSize().padding(top = 40.dp, bottom = 56.dp), w["left"] == WearState.IN_EAR, w["right"] == WearState.IN_EAR, live,
            if (idx == 1) Ice else Color.White, s.noise?.value)
        if (live) Row(Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 20.dp), verticalAlignment = Alignment.Bottom) {
            HeroSide("Left", b?.left, w["left"], Modifier.weight(1f), false)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 4.dp)) {
                val cp = ctx.getSharedPreferences("case", android.content.Context.MODE_PRIVATE)
                LaunchedEffect(b?.case?.percent) { b?.case?.percent?.let { cp.edit().putInt("p", it).apply() } }
                val live = b?.case?.percent != null
                val shownCase = b?.case?.percent ?: cp.getInt("p", -1).takeIf { it >= 0 }
                Text(if (live || shownCase == null) "Case" else "Case · last seen", color = Lo, style = Type.label)
                Counting(shownCase, Type.title, if (live) Mid else Lo, "%")
            }
            HeroSide("Right", b?.right, w["right"], Modifier.weight(1f), true)
        } else Column(Modifier.align(Alignment.BottomCenter).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (s.link == Link.CONNECTING) "Linking…" else "Buds not linked", color = Hi, style = Type.headline)
            if (s.link == Link.DISCONNECTED) {
                Text("Take them out of the case. Close realme Link if it's open.", color = Lo, style = Type.small)
                Action("Connect", Modifier.fillMaxWidth()) { ctx.engine.connect() }
            }
        }
    }
}

@Composable
private fun HeroSide(n: String, lv: ai.sammybuds.protocol.Level?, st: WearState?, modifier: Modifier, end: Boolean) =
    Column(modifier, horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
        Counting(lv?.percent, Type.display.copy(fontSize = 40.sp, lineHeight = 40.sp), when { (lv?.percent ?: 100) <= 20 -> Ember; (lv?.percent ?: 100) <= 40 -> Color(0xFFFFB020); else -> Hi }, "%")
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (lv?.charging == true) Icon(Icons.Rounded.Bolt, "Charging", tint = Volt, modifier = Modifier.size(14.dp))
            Text(n + " · " + when (st) { WearState.IN_EAR -> "in ear"; WearState.OUT_OF_EAR -> "out"; WearState.IN_CASE -> "in case"; else -> "–" },
                color = if (st == WearState.IN_EAR) Volt else Lo, style = Type.label)
        }
    }

/** Big rolling mode name + a springy five-stop selector. */
@Composable
private fun NoiseControl(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val idx = STOPS.indexOfFirst { it.first.wire == s.noise?.value }
    val enabled = s.link == Link.CONNECTED
    var pending by remember { mutableStateOf(-1) }
    val cfg by AutoPrefs.cfg.collectAsStateWithLifecycle()
    val st by Auto.status.collectAsStateWithLifecycle()
    val auto = cfg.smartAnc
    val shown = if (pending >= 0) pending else idx
    val color by animateColorAsState(if (auto) Volt else stopColor(shown), label = "nc")
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(32.dp)).clip(RoundedCornerShape(32.dp)).aura(color, ms = 8000).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Eyebrow("Noise control")
        Segments(listOf("Auto") + STOPS.map { it.second }, if (auto) 0 else shown + 1, enabled = enabled, color = { i -> if (i == 0) Volt else stopColor(i - 1) }) { i ->
            if (i == 0) {
                if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) AutoPrefs.update(ctx) { it.copy(smartAnc = true) }
            } else {
                if (auto) AutoPrefs.update(ctx) { it.copy(smartAnc = false) }
                pending = i - 1
                scope.launch { ctx.engine.setNoise(STOPS[i - 1].first); pending = -1 }
            }
        }
    }
}

/** One row: toggle + live room level. Details live behind (i). */
@Composable
private fun SmartAncRow() {
    val ctx = LocalContext.current
    val cfg by AutoPrefs.cfg.collectAsStateWithLifecycle()
    val st by Auto.status.collectAsStateWithLifecycle()
    var micOk by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val req = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        micOk = r[Manifest.permission.RECORD_AUDIO] == true
        if (micOk) AutoPrefs.update(ctx) { it.copy(smartAnc = true) }
    }
    Block(accent = if (cfg.smartAnc) Volt else null, eyebrow = "Smart ANC",
        info = "Sammy measures how loud the room is for 1.5 s every 20 s and picks Light, Medium or Deep for you.\nNothing is recorded or sent; Android shows its mic dot while it measures.\nIt waits at least a minute between changes, and pauses for 10 minutes if you change noise control yourself.\nSensitivity is in Settings.") {
        ToggleRow("Adapt to the room", null, cfg.smartAnc, icon = Icons.Rounded.Hearing) { on ->
            if (on && !micOk) req.launch(buildList { add(Manifest.permission.RECORD_AUDIO); if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS) }.toTypedArray())
            else AutoPrefs.update(ctx) { it.copy(smartAnc = on) }
        }
        AnimatedVisibility(cfg.smartAnc) {
            Row(verticalAlignment = Alignment.Bottom) {
                Counting(st.ambientDb?.toInt(), Type.display, Hi, " dB")
                Spacer(Modifier.weight(1f))
                val lvl = st.smartLevel?.let { when (it) { AncPolicy.Level.LIGHT -> "Light"; AncPolicy.Level.MEDIUM -> "Medium"; AncPolicy.Level.DEEP -> "Deep" } }
                Column(horizontalAlignment = Alignment.End) {
                    Text(if (st.pausedUntil > System.currentTimeMillis()) "Paused" else "Picked", color = Lo, style = Type.label)
                    Rolling(lvl ?: "—", Type.headline, Volt)
                }
            }
        }
    }
}

/** Horizontal strip of scene cards. */
@Composable
private fun Scenes(s: BudsState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled = s.link == Link.CONNECTED
    Section("Scenes")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Vibe.entries.forEach { v ->
            val on = v.matches(s)
            val sc by animateFloatAsState(if (on) 1.04f else 1f, tween(250), label = "scene")
            Column(Modifier.size(148.dp, 168.dp).graphicsLayer { scaleX = sc; scaleY = sc }.glassOn(RoundedCornerShape(26.dp), on).let { if (on) it.aura(Ice, ring = true, ms = 6000, corner = 26f) else it }
                .press(enabled, HapticFeedbackType.LongPress) { scope.launch { if (on) ctx.engine.endVibe() else ctx.engine.applyVibe(v) } }.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(v.label, color = Hi, style = Type.display.copy(fontSize = 34.sp, lineHeight = 34.sp), modifier = Modifier.weight(1f))
                    if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(Color.White))
                }
                Spacer(Modifier.weight(1f))
                Text(if (on) "On · tap to turn off" else v.tagline, color = if (on) Hi.copy(alpha = 0.85f) else Lo, style = Type.small, maxLines = 2)
            }
        }
    }
}

/** Six compact one-tap actions at the bottom: the things you reach for most. */
@Composable
private fun QuickTiles(s: BudsState, go: (Tab) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun run(a: BudAction) = scope.launch { val m = ctx.engine.run(ctx, a); android.widget.Toast.makeText(ctx, m, android.widget.Toast.LENGTH_SHORT).show() }
    val tiles = listOf(
        Triple("Play", Icons.Rounded.PlayArrow) { run(BudAction.Play(null)) },
        Triple("Home", Icons.Rounded.Home) { run(BudAction.Skill("goplace", "home")) },
        Triple("Find buds", Icons.Rounded.NotificationsActive) { run(BudAction.FindBuds) },
        Triple("Sleep 30", Icons.Rounded.Bedtime) { run(BudAction.Sleep(30)) },
        Triple("Briefing", Icons.Rounded.WbSunny) { run(BudAction.Skill("morning", "")) },
        Triple("Ask", Icons.Rounded.Mic) { WakeState.pause(20_000); Talk.pending.value = true; go(Tab.AI) },
    )
    Section("Shortcuts")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (label, icon, act) ->
                    Column(Modifier.weight(1f).height(84.dp).glass(RoundedCornerShape(24.dp)).press(true, HapticFeedbackType.LongPress) { act() }.padding(14.dp)) {
                        Icon(icon, null, tint = Hi, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.weight(1f))
                        Text(label, color = Hi, style = Type.small.copy(fontSize = 14.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Opens over the Home tab: bars grow from Light to Medium to Deep up to the level you are on, and you can change it right there. */
@Composable
private fun NoiseSheet(s: BudsState, close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by AutoPrefs.cfg.collectAsStateWithLifecycle()
    val st by Auto.status.collectAsStateWithLifecycle()
    val idx = STOPS.indexOfFirst { it.first.wire == s.noise?.value }
    val auto = cfg.smartAnc
    val level = if (auto) when (st.smartLevel) { AncPolicy.Level.LIGHT -> 1; AncPolicy.Level.MEDIUM -> 2; AncPolicy.Level.DEEP -> 3; else -> 0 } else (idx - 1).coerceAtLeast(0)
    var go by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { go = true }
    val f by animateFloatAsState(if (go) level.toFloat() else 0f, tween(1100, easing = FastOutSlowInEasing), label = "lvl")
    val names = listOf("Light", "Medium", "Deep")
    val glow by rememberInfiniteTransition(label = "g").animateFloat(0.6f, 1f, infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "g")
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(20.dp).fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(Color(0xFF0D0E11)).border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(32.dp)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Eyebrow("Noise")
            Column {
                Text(if (auto) "Auto" else if (idx >= 0) STOPS[idx].second else "—", color = Hi, style = Type.display.copy(fontSize = 44.sp, lineHeight = 46.sp))
                Text(if (auto) (if (level > 0) "Now " + names[level - 1] + " · follows the room" else "Listening to the room") else if (idx >= 0) STOP_LINE[idx] else "", color = Lo, style = Type.small)
            }
            Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                names.forEachIndexed { i, n ->
                    val fill = (f - i).coerceIn(0f, 1f)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().height((50 + i * 25).dp).clip(RoundedCornerShape(16.dp)).background(Color(0x14FFFFFF)), contentAlignment = Alignment.BottomCenter) {
                            Box(Modifier.fillMaxWidth().fillMaxHeight(fill).background(Brush.verticalGradient(listOf(Volt.copy(alpha = if (fill >= 1f && i + 1 == level) glow else 1f), Volt.copy(alpha = 0.45f)))))
                        }
                        Text(n, color = if (fill > 0.5f) Hi else Lo, style = Type.label, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            Segments(listOf("Auto") + STOPS.map { it.second }, if (auto) 0 else idx + 1, enabled = s.link == Link.CONNECTED, color = { i -> if (i == 0) Volt else stopColor(i - 1) }) { i ->
                if (i == 0) {
                    if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) AutoPrefs.update(ctx) { it.copy(smartAnc = true) }
                } else {
                    if (auto) AutoPrefs.update(ctx) { it.copy(smartAnc = false) }
                    scope.launch { ctx.engine.setNoise(STOPS[i - 1].first) }
                }
            }
        }
    }
}

/** Opens over the Home tab: totals, then every day you have listened, scrollable. */
@Composable
private fun StatsSheet(close: () -> Unit) {
    val ctx = LocalContext.current
    val days = remember { Stats.all(ctx) }
    val max = (days.maxOfOrNull { it.second } ?: 0).coerceAtLeast(30)
    var go by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { go = true }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(20.dp).fillMaxWidth().heightIn(max = 560.dp).clip(RoundedCornerShape(32.dp)).background(Color(0xFF0D0E11)).border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(32.dp)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Eyebrow("Listening")
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column { Text(Stats.fmt(days.sumOf { it.second }), color = Hi, style = Type.display.copy(fontSize = 34.sp, lineHeight = 36.sp)); Text("Total", color = Lo, style = Type.small) }
                Column { Text(Stats.fmt(if (days.isEmpty()) 0 else days.sumOf { it.second } / days.size), color = Hi, style = Type.display.copy(fontSize = 34.sp, lineHeight = 36.sp)); Text("Daily average", color = Lo, style = Type.small) }
            }
            if (days.isEmpty()) Text("Nothing yet. Wear the buds and it starts counting.", color = Lo, style = Type.body)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(days.size) { i ->
                    val (d, m) = days[i]
                    val w by animateFloatAsState(if (go) (m.toFloat() / max).coerceAtLeast(0.02f) else 0.02f, tween(700, delayMillis = (i * 60).coerceAtMost(600), easing = FastOutSlowInEasing), label = "w")
                    Column {
                        Row(Modifier.fillMaxWidth()) { Text(if (i == 0) "Today" else Stats.label(d), color = Hi, style = Type.small, modifier = Modifier.weight(1f)); Text(Stats.fmt(m), color = Lo, style = Type.small) }
                        Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x14FFFFFF))) {
                            Box(Modifier.fillMaxWidth(w).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(if (i == 0) Volt else Ice.copy(alpha = 0.7f)))
                        }
                    }
                }
            }
        }
    }
}

/** Two squares under the music: noise Auto on the left, today's listening on the right. */
@Composable
private fun StatusSquares(s: BudsState) {
    val ctx = LocalContext.current
    val cfg by AutoPrefs.cfg.collectAsStateWithLifecycle()
    val st by Auto.status.collectAsStateWithLifecycle()
    val idx = STOPS.indexOfFirst { it.first.wire == s.noise?.value }
    val connected = s.link == Link.CONNECTED
    val autoOn = cfg.smartAnc && connected
    val mode = if (cfg.smartAnc) "Auto" else if (idx >= 0) STOPS[idx].second else "—"
    val sub = if (cfg.smartAnc && !connected) "Waiting for the buds" else if (cfg.smartAnc) (st.smartLevel?.let { "Now " + when (it) { AncPolicy.Level.LIGHT -> "Light"; AncPolicy.Level.MEDIUM -> "Medium"; AncPolicy.Level.DEEP -> "Deep" } } ?: "Adapting") else "Tap: Off → Auto → Light → Deep"
    var week by remember { mutableStateOf(Stats.week(ctx)) }
    LaunchedEffect(Unit) { while (true) { week = Stats.week(ctx); kotlinx.coroutines.delay(15_000) } }
    val max = (week.maxOrNull() ?: 0).coerceAtLeast(30)
    var grown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { grown = true }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(0.55f, 1f, infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "pl")
    val scope = rememberCoroutineScope()
    var statsOpen by remember { mutableStateOf(false) }
    var tapStep by remember { mutableStateOf<Int?>(null) }
    // Keep our own place in the loop. Re-sync from the buds only when they report a real mode (Light/Deep/Auto) set elsewhere;
    // an "Off" read-back while we are mid-loop is ignored (buds in the case always report Off), so the loop never falls back to Off/Auto.
    LaunchedEffect(s.noise?.value, cfg.smartAnc) {
        kotlinx.coroutines.delay(1500)
        val d = if (cfg.smartAnc) 1 else if (s.noise?.value == NoiseMode.ANC_LIGHT.wire) 2 else if (s.noise?.value == NoiseMode.ANC.wire) 3 else 0
        if (d != 0 || (tapStep ?: 0) == 0) tapStep = d
    }
    if (statsOpen) StatsSheet { statsOpen = false }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f).aspectRatio(1f).glassOn(RoundedCornerShape(28.dp), autoOn).clip(RoundedCornerShape(28.dp)).let { if (connected) it.aura(Volt, ring = autoOn, ms = 7000) else it }
            .press(true, HapticFeedbackType.LongPress) {
                // Every tap moves one step and loops: Off -> Auto -> Light -> Deep -> Off (rapid taps keep counting before the buds answer)
                if (!connected) { android.widget.Toast.makeText(ctx, "Buds not connected yet", android.widget.Toast.LENGTH_SHORT).show() }
                else {
                    val cur = tapStep ?: if (cfg.smartAnc) 1 else if (s.noise?.value == NoiseMode.ANC_LIGHT.wire) 2 else if (s.noise?.value == NoiseMode.ANC.wire) 3 else 0
                    val next = (cur + 1) % 4
                    tapStep = next
                    when (next) {
                        0 -> { AutoPrefs.update(ctx) { it.copy(smartAnc = false) }; scope.launch { ctx.engine.setNoise(NoiseMode.OFF) } }
                        1 -> if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) AutoPrefs.update(ctx) { it.copy(smartAnc = true) }
                        2 -> { AutoPrefs.update(ctx) { it.copy(smartAnc = false) }; scope.launch { ctx.engine.setNoise(NoiseMode.ANC_LIGHT) } }
                        else -> { AutoPrefs.update(ctx) { it.copy(smartAnc = false) }; scope.launch { ctx.engine.setNoise(NoiseMode.ANC) } }
                    }
                }            }.padding(18.dp)) {
            Icon(Icons.Rounded.Hearing, null, tint = Hi, modifier = Modifier.size(24.dp))
            Spacer(Modifier.weight(1f))
            Text("Noise", color = if (autoOn) Hi.copy(alpha = 0.8f) else Lo, style = Type.label)
            Rolling(mode, Type.display.copy(fontSize = 36.sp, lineHeight = 38.sp), Hi)
            Text(sub, color = if (autoOn) Hi.copy(alpha = 0.8f) else Lo, style = Type.small)
            st.ambientDb?.let { if (autoOn) Text("${it.toInt()} dB room", color = Hi.copy(alpha = 0.8f), style = Type.small) }
        }
        Column(Modifier.weight(1f).aspectRatio(1f).glass(RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp)).aura(Ice, ms = 11000).press(true, HapticFeedbackType.LongPress) { statsOpen = true }.padding(18.dp)) {
            Eyebrow("Listening today")
            Text(Stats.fmt(week.last()), color = Hi, style = Type.display.copy(fontSize = 36.sp, lineHeight = 40.sp))
            Text("Week " + Stats.fmt(week.sum()), color = Lo, style = Type.small)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth().height(54.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                week.forEachIndexed { i, m ->
                    val h by animateFloatAsState(if (grown) 0.1f + 0.9f * m / max else 0.04f, tween(800, delayMillis = i * 90, easing = FastOutSlowInEasing), label = "bar")
                    Box(Modifier.weight(1f).fillMaxHeight(h).clip(RoundedCornerShape(6.dp)).background(if (i == 6) Volt.copy(alpha = pulse) else Mid.copy(alpha = 0.45f)))
                }
            }
        }
    }
}
/** Seven-day listening bars, from minutes the buds were actually in your ears. Stays on the phone. */
@Composable
private fun TodayCard() {
    val ctx = LocalContext.current
    var week by remember { mutableStateOf(Stats.week(ctx)) }
    LaunchedEffect(Unit) { while (true) { week = Stats.week(ctx); kotlinx.coroutines.delay(15_000) } }
    val max = (week.maxOrNull() ?: 0).coerceAtLeast(30)
    var grown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { grown = true }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(0.55f, 1f, infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "pl")
    val days = remember { listOf("S", "M", "T", "W", "T", "F", "S") }
    val dow = remember { java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) - 1 }
    Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(20.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Eyebrow("Listening today")
            Text(Stats.fmt(week.last()), color = Hi, style = Type.display.copy(fontSize = 40.sp, lineHeight = 44.sp))
            Text("This week " + Stats.fmt(week.sum()), color = Lo, style = Type.small)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.Bottom) {
            week.forEachIndexed { i, m ->
                val h by animateFloatAsState(0.08f + 0.92f * m / max, springDefault(), label = "bar")
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.width(14.dp).height((64 * h).dp).clip(RoundedCornerShape(7.dp)).background(if (i == 6) Volt else Mid.copy(alpha = 0.5f)))
                    Text(days[(dow - (6 - i) + 14) % 7], color = Lo, style = Type.small.copy(fontSize = 11.sp))
                }
            }
        }
    }
}