package ai.sammybuds.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow

/** Receives nothing itself: enabling it is what lets Sammy read the media session (title, artist, play state). It never reads notifications. */
class SammyMediaListener : NotificationListenerService() {
    override fun onListenerConnected() { Media.refresh(this) }
    /** Only incoming-call banners are looked at, to learn who is calling. Nothing else is read or stored. */
    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification) {
        val n = sbn.notification
        if (n.category == android.app.Notification.CATEGORY_CALL) {
            LastCall.title = n.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString(); LastCall.at = System.currentTimeMillis()
        }
    }
}

data class NowPlaying(val title: String, val artist: String, val art: Bitmap?, val playing: Boolean, val app: String, val pkg: String)

/** Now playing and transport controls for whatever is playing (Spotify, YouTube Music, ...). Play and pause also work without the access, through media keys. */
object Media {
    val now = MutableStateFlow<NowPlaying?>(null)
    val access = MutableStateFlow(false)
    /** True when we paused playback ourselves, so we only resume what we paused. */
    @Volatile var pausedByUs = false

    fun hasAccess(ctx: Context) = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")?.contains(ctx.packageName) == true

    private fun controller(ctx: Context): MediaController? {
        if (!hasAccess(ctx)) return null
        val sm = ctx.getSystemService(MediaSessionManager::class.java)
        val list = runCatching { sm.getActiveSessions(ComponentName(ctx, SammyMediaListener::class.java)) }.getOrDefault(emptyList())
        return list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull { it.packageName == "com.spotify.music" } ?: list.firstOrNull()
    }

    fun refresh(ctx: Context) {
        access.value = hasAccess(ctx)
        val c = controller(ctx)
        val m = c?.metadata
        now.value = if (c == null || m == null) null else NowPlaying(
            m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Unknown", m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: "",
            m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART),
            c.playbackState?.state == PlaybackState.STATE_PLAYING, appName(ctx, c.packageName), c.packageName)
    }

    private fun appName(ctx: Context, pkg: String) = when (pkg) {
        "com.spotify.music" -> "Spotify"
        else -> runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() })
    }

    fun isPlaying(ctx: Context) = (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive

    private fun key(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    fun play(ctx: Context) { pausedByUs = false; controller(ctx)?.transportControls?.play() ?: key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY) }
    fun pause(ctx: Context) { controller(ctx)?.transportControls?.pause() ?: key(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE) }
    fun next(ctx: Context) { controller(ctx)?.transportControls?.skipToNext() ?: key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
    fun previous(ctx: Context) { controller(ctx)?.transportControls?.skipToPrevious() ?: key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
    fun toggle(ctx: Context) { if (isPlaying(ctx)) pause(ctx) else play(ctx) }

    private const val SPOTIFY = "com.spotify.music"
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    private fun spotifySession(ctx: Context): MediaController? {
        if (!hasAccess(ctx)) return null
        val sm = ctx.getSystemService(MediaSessionManager::class.java)
        return runCatching { sm.getActiveSessions(ComponentName(ctx, SammyMediaListener::class.java)) }.getOrDefault(emptyList()).firstOrNull { it.packageName == SPOTIFY }
    }

    /** Wakes Spotify without showing it: a media-button press sent straight to its receiver, then waits for its session. */
    /** Starts Spotify's background service with no screen. */
    fun wakeSpotifyBg(ctx: Context) {
        for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            ctx.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(SPOTIFY).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(a, KeyEvent.KEYCODE_MEDIA_PLAY)))
    }

    private suspend fun wakeSpotify(ctx: Context): MediaController? {
        spotifySession(ctx)?.let { return it }
        if (runCatching { ctx.packageManager.getPackageInfo(SPOTIFY, 0) }.isFailure) return null
        for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            ctx.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(SPOTIFY).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(a, KeyEvent.KEYCODE_MEDIA_PLAY)))
        repeat(16) { kotlinx.coroutines.delay(500); spotifySession(ctx)?.let { return it } }
        return null
    }

    /** Resume Spotify in the background (no screen needed). */
    fun playSpotify(ctx: Context) { pausedByUs = false; bg.launch { (wakeSpotify(ctx)?.transportControls?.play()) ?: key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY) } }

    /** "Play <something>": asks Spotify (or the active player) to search and play it. Nothing is typed into Spotify; it is the standard media-search request. */
    /** Plays a search through Spotify's official API (background, no screen). Returns what to tell the user. */
    suspend fun playQuery(ctx: Context, q: String?): String { pausedByUs = false; return SpotifyApi.play(ctx, q) }

    fun navigate(ctx: Context, dest: String) {
        val u = android.net.Uri.parse("google.navigation:q=" + android.net.Uri.encode(dest))
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    fun mapSearch(ctx: Context, q: String) {
        val u = android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(q))
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun openSpotify(ctx: Context) {
        val i = ctx.packageManager.getLaunchIntentForPackage("com.spotify.music") ?: return
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun grantAccess(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Set by the Home "Talk to Sammy" button; the chat screen starts listening when it sees it. */
object Talk { val pending = MutableStateFlow(false) }

/** Home card: album art, title, controls. Until access is allowed it offers to connect. */
@Composable
internal fun NowPlayingCard() {
    val ctx = LocalContext.current
    val np by Media.now.collectAsStateWithLifecycle()
    val access by Media.access.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { while (true) { Media.refresh(ctx); delay(1000) } }
    Block(eyebrow = np?.app ?: "Music", accent = if (np?.playing == true) Volt else null,
        info = "Sammy reads what's playing from Android's media session so it can show it and control it. It only looks at the incoming-call banner to say who is calling, and nothing leaves the phone.\nTo allow it, switch on \"Sammy\" in Notification access. If Android says the setting is restricted, open Sammy's App info, tap ⋮ and choose Allow restricted settings.\nPlay, pause and next also work without this.\nAuto-play rules are under Buds → Routines.") {
        if (!access) Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.MusicNote, Hi, Panel2, 56.dp); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) { Text("Connect Spotify", color = Hi, style = Type.title); Text("Show what's playing here", color = Lo, style = Type.small) }
            Ghost("Allow") { Media.grantAccess(ctx) }
        } else {
            val n = np
            Row(verticalAlignment = Alignment.CenterVertically) {
                val playing = n?.playing == true
                val glow by animateColorAsState(remember(n?.title, n?.art != null) { vibrant(n?.art) }, tween(700), label = "glow")
                val beat by rememberInfiniteTransition(label = "beat").animateFloat(1f, 1.06f, infiniteRepeatable(tween(650, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b")
                val sc by animateFloatAsState(if (playing) beat else 1f, tween(300), label = "sc")
                val gl by animateFloatAsState(if (playing) 1f else 0f, tween(600), label = "gl")
                Box(Modifier.size(64.dp).drawBehind { drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.55f * gl), Color.Transparent), center, size.width * 1.1f), size.width * 1.1f) }
                    .graphicsLayer { scaleX = sc; scaleY = sc }.clip(RoundedCornerShape(16.dp)).background(Panel2), contentAlignment = Alignment.Center) {
                    if (n?.art != null) Image(n.art.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Icon(Icons.Rounded.MusicNote, null, tint = Lo, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    AnimatedContent(n?.title ?: "Nothing playing", label = "title") { Text(it, color = Hi, style = Type.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                    Text(n?.artist.orEmpty().ifEmpty { "Tap play to start Spotify" }, color = Lo, style = Type.small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                Transport(Icons.Rounded.SkipPrevious, "Previous", false) { Media.previous(ctx) }
                Transport(if (n?.playing == true) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (n?.playing == true) "Pause" else "Play", true) {
                    Media.pausedByUs = false
                    if (n == null || n.pkg != "com.spotify.music" && !n.playing) Media.playSpotify(ctx) else Media.toggle(ctx)
                }
                Transport(Icons.Rounded.SkipNext, "Next", false) { Media.next(ctx) }
            }
            val bars by animateColorAsState(remember(n?.title, n?.art != null) { vibrant(n?.art) }, tween(700), label = "bars")
            EqBars(bars, n?.playing == true)
            if (n == null) Ghost("Open Spotify", Modifier.fillMaxWidth()) { Media.openSpotify(ctx) }
        }
    }
}

/** The most colourful, bright colour on the cover, so every song gets its own palette (grey covers fall back to green). */
internal fun vibrant(art: Bitmap?): Color {
    if (art == null) return Volt
    return runCatching {
        val s = Bitmap.createScaledBitmap(art, 24, 24, true)
        val hsv = FloatArray(3)
        val w = FloatArray(12); val sat = FloatArray(12); val vv = FloatArray(12)
        for (x in 0 until 24) for (y in 0 until 24) {
            android.graphics.Color.colorToHSV(s.getPixel(x, y), hsv)
            val score = hsv[1] * hsv[2]
            if (hsv[2] < 0.2f || hsv[1] < 0.2f) continue
            val b = (hsv[0] / 30f).toInt().coerceIn(0, 11)
            w[b] += score; sat[b] += hsv[1] * score; vv[b] += hsv[2] * score
        }
        val b = w.indices.maxByOrNull { w[it] } ?: 0
        if (w[b] < 0.5f) return Volt
        // hue back from the bucket centre, then lift saturation and brightness so it glows on black
        Color(android.graphics.Color.HSVToColor(floatArrayOf(b * 30f + 15f, (sat[b] / w[b]).coerceAtLeast(0.7f), 1f)))
    }.getOrDefault(Volt)
}

/** Bouncing equaliser bars that fade to flat lines when music is paused. */
@Composable
private fun EqBars(color: Color, active: Boolean) {
    val t by rememberInfiniteTransition(label = "eq").animateFloat(0f, 6.2832f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "t")
    val amp by animateFloatAsState(if (active) 1f else 0f, tween(600), label = "amp")
    Canvas(Modifier.fillMaxWidth().height(40.dp)) {
        val n = 30; val gap = 4.dp.toPx(); val w = (size.width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val v = 0.5f + 0.5f * kotlin.math.sin(t * (1 + i % 3) + i * 0.8f)
            val env = 0.55f + 0.45f * kotlin.math.sin(i * 0.35f + 1f)
            val h = (3.dp.toPx() + (size.height - 3.dp.toPx()) * v * env * amp)
            val hsv = FloatArray(3); android.graphics.Color.colorToHSV(color.toArgb(), hsv)
            val c = Color(android.graphics.Color.HSVToColor(floatArrayOf((hsv[0] + 70f * i / n) % 360f, hsv[1], hsv[2])))
            drawRoundRect(c.copy(alpha = 0.35f + 0.65f * v * amp), Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(w / 2))
        }
    }
}

@Composable
private fun Transport(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, big: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (big) Volt else Panel2, label = "tr")
    Box(Modifier.size(if (big) 64.dp else 52.dp).clip(CircleShape).background(bg).press(haptic = HapticFeedbackType.LongPress, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = if (big) Ink else Hi, modifier = Modifier.size(if (big) 32.dp else 26.dp))
    }
}
