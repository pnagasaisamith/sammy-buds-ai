package ai.sammybuds.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

// ───────────── Colour: OLED black, one loud accent ─────────────
internal val Ink = Color(0xFF000000)
internal val Panel = Color(0xFF111112)
internal val Panel2 = Color(0x26FFFFFF)     // glass tint
internal val SolidPanel2 = Color(0xFF1D1D1F)
internal val Line = Color(0xFF2C2C2E)
internal val Volt = Color(0xFFFFFFFF)      // selected / on: white
internal val Ice = Color(0xFFA9B4C2)       // aware / cloud: cool grey
internal val Ember = Color(0xFFFF453A)     // warnings only
internal val Hi = Color(0xFFF5F5F7)
internal val Mid = Color(0xFFA1A1A6)       // secondary text
internal val Lo = Color(0xFF86868B)        // tertiary text, 5:1 on Panel

// ───────────── Type: Roboto Flex, one variable font, four voices ─────────────
@OptIn(ExperimentalTextApi::class)
private fun flex(w: Int, wdth: Float, opsz: Float) = Font(
    R.font.roboto_flex, FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.width(wdth), FontVariation.Setting("opsz", opsz)),
)

/** Body / UI text. */
internal val Sans = FontFamily(flex(400, 100f, 14f), flex(500, 100f, 14f), flex(600, 100f, 16f), flex(700, 100f, 18f), flex(800, 100f, 24f), flex(900, 100f, 28f))
/** Condensed black for big numbers and screen titles. */
internal val Display = FontFamily(flex(600, 100f, 24f))
/** Expanded caps for labels. */
internal val Wide = FontFamily(flex(500, 100f, 13f))

internal object Type {
    val hero = TextStyle(fontFamily = Display, fontSize = 60.sp, lineHeight = 64.sp, letterSpacing = (-1.5).sp, fontFeatureSettings = "tnum")
    val display = TextStyle(fontFamily = Display, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-1).sp, fontFeatureSettings = "tnum")
    val headline = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.3).sp)
    val title = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 22.sp)
    val body = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp)
    val small = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp)
    val label = TextStyle(fontFamily = Wide, fontSize = 13.sp, lineHeight = 16.sp)
}

@Composable
fun SammyTheme(content: @Composable () -> Unit) {
    val t = Typography()
    fun TextStyle.f() = copy(fontFamily = Sans)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Volt, onPrimary = Ink, secondary = Ice, background = Ink, surface = Panel, onSurface = Hi,
            onBackground = Hi, surfaceVariant = SolidPanel2, onSurfaceVariant = Mid, outline = Line, outlineVariant = Line,
            surfaceContainer = SolidPanel2, surfaceContainerHigh = SolidPanel2, surfaceContainerLow = Panel,
        ),
        typography = Typography(
            displayLarge = t.displayLarge.f(), displayMedium = t.displayMedium.f(), displaySmall = t.displaySmall.f(),
            headlineLarge = t.headlineLarge.f(), headlineMedium = t.headlineMedium.f(), headlineSmall = t.headlineSmall.f(),
            titleLarge = t.titleLarge.f(), titleMedium = t.titleMedium.f(), titleSmall = t.titleSmall.f(),
            bodyLarge = Type.body.copy(color = Hi), bodyMedium = t.bodyMedium.f(), bodySmall = t.bodySmall.f(),
            labelLarge = t.labelLarge.f(), labelMedium = t.labelMedium.f(), labelSmall = t.labelSmall.f(),
        ),
        content = content,
    )
}

@Composable internal fun budsState(): State<BudsState> = LocalContext.current.engine.state.collectAsStateWithLifecycle()

// ───────────── Motion ─────────────
/** M3 Expressive spatial springs (damping / stiffness). */
internal fun <T> springFast() = spring<T>(dampingRatio = 0.6f, stiffness = 800f)
internal fun <T> springDefault() = spring<T>(dampingRatio = 0.8f, stiffness = 380f)

/** Press feedback: squish on touch, haptic tick, no grey ripple. */
@Composable
internal fun Modifier.press(enabled: Boolean = true, haptic: HapticFeedbackType? = HapticFeedbackType.TextHandleMove, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (down) 0.94f else 1f, springFast(), label = "press")
    val h = LocalHapticFeedback.current
    return graphicsLayer { scaleX = sc; scaleY = sc }
        .clickable(src, null, enabled) { haptic?.let { h.performHapticFeedback(it) }; onClick() }
}

/** Staggered entrance: each item rises and fades in, 45 ms after the previous one. */
@Composable
internal fun Reveal(index: Int, content: @Composable () -> Unit) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(index * 45L); a.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 220f)) }
    Column(Modifier.graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 36.dp.toPx() }, verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

/** Text that rolls to its new value. */
@Composable
internal fun Rolling(text: String, style: TextStyle, color: Color = Hi, modifier: Modifier = Modifier, up: Boolean = true) =
    AnimatedContent(text, modifier, transitionSpec = {
        (slideInVertically(springDefault()) { if (up) it else -it } + fadeIn(tween(160))) togetherWith
            (slideOutVertically(springDefault()) { if (up) -it else it } + fadeOut(tween(90)))
    }, label = "roll") { Text(it, style = style, color = color, maxLines = 1) }

/** Number that counts to its new value. */
@Composable
internal fun Counting(value: Int?, style: TextStyle, color: Color = Hi, suffix: String = "", modifier: Modifier = Modifier) {
    val v by animateIntAsState(value ?: 0, tween(700), label = "count")
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(if (value == null) "–" else "$v", style = style, color = color)
        if (value != null && suffix.isNotEmpty()) Text(suffix, style = style.copy(fontSize = style.fontSize * 0.42f), color = color.copy(alpha = 0.7f),
            modifier = Modifier.padding(bottom = (style.fontSize.value * 0.14f).dp, start = 2.dp))
    }
}

// ───────────── Text ─────────────
@Composable internal fun Eyebrow(s: String, color: Color = Lo, modifier: Modifier = Modifier) = Text(s, modifier, color = color, style = Type.label)
@Composable internal fun Body(s: String, color: Color = Mid, size: TextUnit = 15.sp, modifier: Modifier = Modifier) =
    Text(s, modifier, color = color, style = Type.body.copy(fontSize = size, lineHeight = (size.value * 1.4f).sp))
@Composable internal fun Title(s: String, size: TextUnit = 22.sp, color: Color = Hi) = Text(s, color = color, style = Type.headline.copy(fontSize = size, lineHeight = (size.value * 1.18f).sp))
@Composable internal fun BigNumber(s: String, size: TextUnit = 56.sp, color: Color = Hi, modifier: Modifier = Modifier) =
    Text(s, modifier, color = color, style = Type.display.copy(fontSize = size, lineHeight = size), maxLines = 1)

/** Section heading outside cards. */
@Composable
internal fun Section(s: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) =
    Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(s, Modifier.weight(1f), color = Hi, style = Type.headline)
        trailing?.invoke()
    }

// ───────────── Surfaces: liquid glass ─────────────
/** Frosted glass: translucent body with a bright top-left rim and a faint bottom-right one. */
internal fun Modifier.glassOn(shape: androidx.compose.ui.graphics.Shape, on: Boolean, tint: Color = Color.White): Modifier = if (!on) glass(shape) else this.clip(shape)
    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(tint.copy(alpha = 0.50f), tint.copy(alpha = 0.18f), tint.copy(alpha = 0.32f))))
    .border(1.dp, androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xE6FFFFFF), Color(0x33FFFFFF), Color(0xAAFFFFFF))), shape)

internal fun Modifier.glass(shape: androidx.compose.ui.graphics.Shape): Modifier = this.clip(shape)
    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0x30FFFFFF), Color(0x0DFFFFFF), Color(0x1AFFFFFF))))
    .border(1.dp, androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0x99FFFFFF), Color(0x12FFFFFF), Color(0x55FFFFFF))), shape)

/** Slow drifting colour behind everything, so the glass has something to refract. */
@Composable
internal fun Aurora(modifier: Modifier = Modifier) {
    val tr = androidx.compose.animation.core.rememberInfiniteTransition(label = "aurora")
    val a by tr.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(18000, easing = androidx.compose.animation.core.LinearEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "a")
    androidx.compose.foundation.Canvas(modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        fun blob(c: Color, cx: Float, cy: Float, r: Float) = drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(c, Color.Transparent), androidx.compose.ui.geometry.Offset(cx, cy), r), r, androidx.compose.ui.geometry.Offset(cx, cy))
        blob(Color(0x663B6BFF), w * (0.15f + 0.5f * a), h * 0.18f, w * 0.85f)
        blob(Color(0x559B4DFF), w * (0.95f - 0.6f * a), h * 0.5f, w * 0.8f)
        blob(Color(0x4400C2B8), w * (0.2f + 0.4f * a), h * (0.85f - 0.15f * a), w * 0.8f)
    }
}
/** Card. One optional line of copy; longer explanations go in [info] (opens a sheet). */
@Composable
internal fun Block(modifier: Modifier = Modifier, eyebrow: String? = null, title: String? = null, sub: String? = null,
                   accent: Color? = null, info: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val border by animateColorAsState(accent?.copy(alpha = 0.6f) ?: Color.Transparent, label = "edge")
    Column(
        modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp))
            .drawBehind {
                val c = accent ?: Color(0xFF8FB4FF)
                drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(c.copy(alpha = if (accent != null) 0.22f else 0.10f), Color.Transparent), androidx.compose.ui.geometry.Offset(size.width, 0f), size.width * 0.75f), size.width * 0.75f, androidx.compose.ui.geometry.Offset(size.width, 0f))
            }
            .border(1.dp, border, RoundedCornerShape(28.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (eyebrow != null || info != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Eyebrow(eyebrow ?: "", accent ?: Lo, Modifier.weight(1f))
            info?.let { InfoDot(eyebrow ?: "", it) }
        }
        title?.let { Title(it) }
        sub?.let { Body(it) }
        content()
    }
}

/** (i) that opens a bottom sheet with the long explanation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InfoDot(title: String, text: String) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.size(36.dp).clip(CircleShape).press { open = true }, contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Info, "About $title", tint = Lo, modifier = Modifier.size(20.dp))
    }
    if (open) ModalBottomSheet({ open = false }, containerColor = Panel, contentColor = Hi) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Title(title.replaceFirstChar { it.uppercase() })
            text.split("\n").forEach { Body(it) }
        }
    }
}

// ───────────── Controls ─────────────
@Composable
internal fun Action(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Volt, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 54.dp).glassOn(CircleShape, enabled, if (color == Volt) Color.White else color).press(enabled, HapticFeedbackType.LongPress, onClick).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        icon?.let { Icon(it, null, tint = if (enabled) Hi else Lo, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, color = if (enabled) Hi else Lo, style = Type.title.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
internal fun Ghost(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Hi, icon: ImageVector? = null, onClick: () -> Unit) =
    Row(
        modifier.heightIn(min = 48.dp).clip(CircleShape).border(1.dp, Line, CircleShape).press(enabled, onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        icon?.let { Icon(it, null, tint = if (enabled) color else Lo, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, color = if (enabled) color else Lo, style = Type.small.copy(fontWeight = FontWeight.Bold), maxLines = 1)
    }

@Composable
internal fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, accent: Color = Volt, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) accent else Panel2, springDefault(), label = "chip")
    val fg by animateColorAsState(when { selected -> Ink; enabled -> Hi; else -> Lo }, label = "chipfg")
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(bg).press(enabled && !selected, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, style = Type.small.copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.Center, maxLines = 1) }
}

/** Segmented control with a thumb that springs between options. */
@Composable
internal fun Segments(items: List<String>, selected: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
                      color: (Int) -> Color = { Volt }, height: Dp = 56.dp, onPick: (Int) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth().height(height).clip(CircleShape).background(Panel2).padding(4.dp)) {
        val w = maxWidth / items.size
        val x by animateDpAsState(w * selected.coerceAtLeast(0), springFast(), label = "thumb")
        val tc by animateColorAsState(if (selected >= 0) color(selected) else Color.Transparent, label = "thumbc")
        if (selected >= 0) Box(Modifier.offset(x = x).width(w).fillMaxHeight().clip(CircleShape).background(tc))
        Row(Modifier.fillMaxSize()) {
            items.forEachIndexed { i, l ->
                val fg by animateColorAsState(when { i == selected -> Ink; enabled -> Hi; else -> Lo }, label = "segfg")
                Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).press(enabled && i != selected, HapticFeedbackType.LongPress) { onPick(i) },
                    contentAlignment = Alignment.Center) { Text(l, color = fg, style = Type.small.copy(fontWeight = FontWeight.ExtraBold), maxLines = 1) }
            }
        }
    }
}

/** Row with an optional icon, a title, one short line and a switch. */
@Composable
internal fun ToggleRow(title: String, sub: String?, on: Boolean, enabled: Boolean = true, icon: ImageVector? = null, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).press(enabled, null) { onToggle(!on) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        icon?.let { IconBadge(it, if (on) Volt else Mid, if (on) Volt.copy(alpha = 0.14f) else Panel2); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Hi else Lo, style = Type.title)
            sub?.let { Text(it, color = Lo, style = Type.small, maxLines = 2) }
        }
        Spacer(Modifier.width(12.dp))
        Knob(on, enabled)
    }
}

@Composable
internal fun IconBadge(icon: ImageVector, tint: Color, bg: Color = Panel2, size: Dp = 44.dp) =
    Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }

@Composable
internal fun Knob(on: Boolean, enabled: Boolean = true) {
    val x by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 700f), label = "knob")
    val bg by animateColorAsState(if (on && enabled) Volt else Panel2, label = "knobbg")
    Box(Modifier.size(56.dp, 34.dp).clip(CircleShape).background(bg).border(1.dp, if (on) Color.Transparent else Line, CircleShape).padding(4.dp)) {
        Box(Modifier.size(26.dp).graphicsLayer { translationX = x * 22.dp.toPx(); val s = 1f + 0.12f * (1f - kotlin.math.abs(x - 0.5f) * 2f); scaleX = s }
            .clip(CircleShape).background(if (on) Ink else Mid))
    }
}

@Composable
internal fun Stat(label: String, value: String, modifier: Modifier = Modifier, color: Color = Hi) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Panel2).padding(14.dp)) {
        Text(value, color = color, style = Type.headline.copy(fontSize = 20.sp), maxLines = 1)
        Text(label, color = Lo, style = Type.small)
    }
}

@Composable
internal fun Meter(frac: Float, color: Color = Volt, modifier: Modifier = Modifier) {
    val f by animateFloatAsState(frac.coerceIn(0f, 1f), springDefault(), label = "meter")
    Box(modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Panel2)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(CircleShape).background(color))
    }
}

@Composable internal fun Dot(color: Color, size: Int = 8) = Box(Modifier.size(size.dp).clip(CircleShape).background(color))
