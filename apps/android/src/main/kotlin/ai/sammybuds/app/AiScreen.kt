package ai.sammybuds.app

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

private data class ChatLine(val me: Boolean, val text: String, val cloud: Boolean = false, val did: String? = null)

@Composable
internal fun fieldColors() = OutlinedTextFieldDefaults.colors(focusedBorderColor = Volt, unfocusedBorderColor = Line, cursorColor = Volt,
    focusedTextColor = Hi, unfocusedTextColor = Hi, focusedLabelColor = Volt, unfocusedLabelColor = Mid, focusedContainerColor = Panel2, unfocusedContainerColor = Panel2)

@Composable
internal fun AiScreen() {
    var mode by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    Reveal(0) { ScreenHeader(if (mode == 0) "Sammy" else "Translate") }
    Reveal(1) { Segments(listOf("Chat", "Translate"), mode, height = 52.dp) { mode = it } }
    if (mode == 0) Chat() else AutoTranslateView()
}

@Composable
private fun Chat() {
    val ctx = LocalContext.current
    val s by budsState()
    val scope = rememberCoroutineScope()
    val prefs = remember { AssistantPrefs(ctx) }
    val voice = remember { Voice(ctx) }
    DisposableEffect(Unit) { onDispose { voice.shutdown() } }
    var input by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(false) }
    val chat = remember { mutableStateListOf<ChatLine>() }
    val cloud = prefs.cloudOn && prefs.keys.isNotEmpty()
    val open = LocalOpenSettings.current

    fun send(text: String) {
        if (text.isBlank() || thinking) return
        voice.stop()
        val history = chat.map { it.me to it.text }
        chat += ChatLine(true, text); input = ""; thinking = true
        scope.launch {
            val t0 = System.currentTimeMillis()
            var usedCloud = cloud
            val quick = LocalIntents.parse(text)
            if (quick != null) usedCloud = false
            val reply = if (quick != null) quick else if (cloud) runCatching { GeminiBrain(prefs).ask(text, s.summary(), history) }.getOrElse { e ->
                usedCloud = false
                LocalIntents.parse(text)?.copy(say = "Cloud unavailable, did it on the phone.")
                    ?: AssistantReply("Cloud unavailable: ${e.message?.take(120)}", emptyList(), "error")
            } else LocalIntents.parse(text) ?: AssistantReply(
                "I can change noise, scenes, EQ and effects offline. For real conversation add a Gemini key in Settings.", emptyList(), "on-device")
            val results = reply.actions.map { ctx.engine.run(ctx, it) }
            val phoneRes = reply.actions.zip(results).filter { it.first is BudAction.Play || it.first is BudAction.Call || it.first is BudAction.OpenApp || it.first is BudAction.Volume || it.first is BudAction.Torch || it.first is BudAction.Timer || it.first is BudAction.Sleep || it.first is BudAction.FindBuds || it.first is BudAction.StopRing || it.first is BudAction.Info || it.first is BudAction.Remember || it.first is BudAction.Recall || it.first is BudAction.Skill || it.first is BudAction.Remind }.map { it.second }
            val say = if (phoneRes.isNotEmpty()) phoneRes.joinToString(" ") else if (reply.actions.contains(BudAction.Battery)) "${reply.say} ${results.last()}" else reply.say
            val failed = results.firstOrNull { it.contains("failed") }
            val did = (reply.actions.map { it.describe() } + "%.1f s".format((System.currentTimeMillis() - t0) / 1000.0)).joinToString(" · ")
            chat += ChatLine(false, say + (failed?.let { "\n$it" } ?: ""), usedCloud, did)
            if (prefs.speak) voice.say(say)
            thinking = false
        }
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { send(it) }
    }
    fun listen() {
        voice.stop()
        runCatching {
            speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Talk to Sammy"))
        }.onFailure { chat += ChatLine(false, "No speech recognizer on this phone.") }
    }

    val talk by Talk.pending.collectAsStateWithLifecycle()
    LaunchedEffect(talk) { if (talk) { Talk.pending.value = false; kotlinx.coroutines.delay(350); listen() } }
    if (chat.isEmpty()) Reveal(2) {
        Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Ask me anything,\nor just say it.", color = Hi, style = Type.display.copy(fontSize = 36.sp, lineHeight = 42.sp, letterSpacing = (-0.5).sp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clip(CircleShape).background(Panel2).press(onClick = open).padding(horizontal = 14.dp, vertical = 10.dp)) {
                Icon(if (cloud) Icons.Rounded.Cloud else Icons.Rounded.PhoneAndroid, null, tint = if (cloud) Ice else Volt, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (cloud) "Gemini" else "On the phone only", color = Hi, style = Type.small)
            }
        }
    }
    if (chat.isEmpty()) Reveal(3) {
        val tiles = listOf("Play my music" to "play", "Navigate home" to "navigate to home", "Nearest petrol pump" to "navigate to nearest petrol pump",
            "Flashlight" to "flashlight", "Timer 10 min" to "timer 10 minutes", "Deep noise cancelling" to "noise cancelling on", "Battery" to "battery", "Volume up" to "volume up")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (label, cmd) ->
                        Box(Modifier.weight(1f).height(68.dp).glass(RoundedCornerShape(22.dp)).press(haptic = HapticFeedbackType.LongPress) { send(cmd) }.padding(horizontal = 16.dp),
                            contentAlignment = Alignment.CenterStart) { Text(label, color = Hi, style = Type.title, maxLines = 2) }
                    }
                }
            }
        }
    }
    chat.forEachIndexed { i, line -> key(i) { Bubble(line) } }
    if (thinking) TypingDots(cloud)

    // Composer
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Message Sammy", color = Lo) }, singleLine = true,
            colors = fieldColors(), shape = CircleShape)
        val canSend = input.isNotBlank() && !thinking
        val bg by animateColorAsState(if (canSend) Volt else Panel2, label = "send")
        Box(Modifier.size(56.dp).clip(CircleShape).background(bg).press(haptic = HapticFeedbackType.LongPress) { if (canSend) send(input) else listen() },
            contentAlignment = Alignment.Center) {
            Icon(if (canSend) Icons.AutoMirrored.Rounded.Send else Icons.Rounded.Mic, if (canSend) "Send" else "Talk", tint = if (canSend) Ink else Hi)
        }
    }
    if (chat.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Ghost("Stop voice", icon = Icons.Rounded.VolumeOff) { voice.stop() }
        Ghost("Clear") { chat.clear() }
    }
}

@Composable
private fun Bubble(line: ChatLine) {
    val a = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, springDefault()) }
    Box(Modifier.fillMaxWidth().graphicsLayer { alpha = a.value; translationY = (1 - a.value) * 24.dp.toPx() },
        contentAlignment = if (line.me) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(Modifier.fillMaxWidth(0.86f).wrapContentWidth(if (line.me) Alignment.End else Alignment.Start)
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = if (line.me) 24.dp else 6.dp, bottomEnd = if (line.me) 6.dp else 24.dp))
            .background(if (line.me) Volt else Panel2).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(line.text, color = if (line.me) Ink else Hi, style = Type.body.copy(fontSize = 16.sp, lineHeight = 22.sp))
            line.did?.let {
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (line.cloud) { Icon(Icons.Rounded.Cloud, "Answered by Gemini", tint = Ice, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(6.dp)) }
                    Text(it, color = if (line.cloud) Ice else Volt, style = Type.small.copy(fontSize = 12.sp))
                }
            }
        }
    }
}

@Composable
private fun TypingDots(cloud: Boolean) {
    val t = rememberInfiniteTransition(label = "dots")
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(Panel2).padding(horizontal = 18.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (cloud) { Icon(Icons.Rounded.Cloud, "Asking Gemini", tint = Ice, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
        repeat(3) { i ->
            val y by t.animateFloat(0f, 1f, infiniteRepeatable(tween(420, delayMillis = i * 120), RepeatMode.Reverse), label = "d$i")
            Box(Modifier.size(8.dp).graphicsLayer { translationY = -y * 6.dp.toPx() }.clip(CircleShape).background(if (cloud) Ice else Volt))
        }
    }
}

@Composable
private fun AutoTranslateView() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val at = remember { AutoTranslator(ctx) }
    DisposableEffect(Unit) { onDispose { at.close() } }
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var me by remember { mutableStateOf(at.me) }
    var them by remember { mutableStateOf<Lang?>(null) }
    var level by remember { mutableStateOf(0f) }
    var partial by remember { mutableStateOf("") }
    val log = remember { mutableStateListOf<Heard>() }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    LaunchedEffect(running) { while (running) { level = at.level; partial = at.partial; kotlinx.coroutines.delay(80) } }
    val ring by animateFloatAsState(if (running) 1f + (level.coerceIn(0f, 10f) / 10f) * 0.4f else 1f, springFast(), label = "lvl")
    val breathe by rememberInfiniteTransition(label = "br").animateFloat(1f, 1.06f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "b")
    val bg by animateColorAsState(if (running) Volt else Panel2, label = "talk")

    Reveal(2) {
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(36.dp)).padding(vertical = 28.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LangPick(me, Volt) { me = it; at.me = it }
                Icon(Icons.Rounded.SwapHoriz, null, tint = Lo, modifier = Modifier.padding(horizontal = 10.dp).size(28.dp))
                Text((them?.name ?: "Anyone"), color = Ice, style = Type.display.copy(fontSize = 30.sp, lineHeight = 30.sp),
                    modifier = Modifier.press(them != null) { them = null; at.them = null })
            }
            Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(200.dp).graphicsLayer { val k = if (running) ring else breathe; scaleX = k; scaleY = k }.clip(CircleShape)
                    .background((if (running) Volt else Hi).copy(alpha = 0.10f)))
                Box(Modifier.size(150.dp).clip(CircleShape).background(bg).press(haptic = HapticFeedbackType.LongPress) {
                    if (running) { running = false; job?.cancel(); at.stop(); status = "" }
                    else {
                        running = true
                        job = scope.launch {
                            var misses = 0
                            while (running) {
                                val h = runCatching { at.turn { status = it } }.getOrElse { e -> status = e.message?.take(90) ?: "Error"; kotlinx.coroutines.delay(2000); null }
                                if (h != null) { log.add(0, h); them = at.them; misses = 0 } else if (++misses >= 6) { running = false; status = "Stopped: nobody talking" }
                            }
                        }
                    }
                }, contentAlignment = Alignment.Center) {
                    Icon(if (running) Icons.Rounded.Stop else Icons.Rounded.Mic, if (running) "Stop" else "Start", tint = if (running) Ink else Hi, modifier = Modifier.size(56.dp))
                }
            }
            AnimatedVisibility(running && partial.isNotBlank(), enter = fadeIn() + slideInVertically { it / 2 }) {
                Text(partial, color = Hi, style = Type.headline, modifier = Modifier.animateContentSize())
            }
            Text(status.ifEmpty { if (running) "Listening" else "Tap and talk. Any language." }, color = if (running) Volt else Lo, style = Type.small)
        }
    }
    log.take(8).forEachIndexed { i, h ->
        key(h.hashCode(), i) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(if (h.mine) Panel2 else Ice.copy(alpha = 0.10f))
                .border(1.dp, if (h.mine) Line else Ice.copy(alpha = 0.5f), RoundedCornerShape(26.dp)).padding(18.dp)) {
                Text("${if (h.mine) "You" else "Them"} · ${h.from.name} → ${h.to.name}", color = if (h.mine) Volt else Ice, style = Type.label)
                Text(h.out, color = Hi, style = Type.headline.copy(fontSize = 24.sp, lineHeight = 30.sp), modifier = Modifier.padding(top = 8.dp))
                Text(h.text, color = Lo, style = Type.small, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun LangPick(sel: Lang, color: androidx.compose.ui.graphics.Color, onPick: (Lang) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(sel.name, color = color, style = Type.display.copy(fontSize = 30.sp, lineHeight = 30.sp), modifier = Modifier.press { open = true })
        DropdownMenu(open, { open = false }, containerColor = Panel2) { LANGS.forEach { l -> DropdownMenuItem({ Text(l.name, color = if (l == sel) Volt else Hi) }, { open = false; onPick(l) }) } }
    }
}

@Composable
internal fun LangRow(label: String, sel: Lang, onPick: (Lang) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).background(Panel2).press { open = true }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = Mid, style = Type.body); Text(sel.name, color = Hi, style = Type.title)
        }
        DropdownMenu(open, { open = false }, containerColor = Panel2) { LANGS.forEach { l -> DropdownMenuItem({ Text(l.name) }, { open = false; onPick(l) }) } }
    }
}
