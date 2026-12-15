package ai.sammybuds.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { engine.connect() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AutoPrefs.load(this)
        val needed = buildList { if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT) }
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) engine.connect() else perms.launch(needed.toTypedArray())
        // Automations need to be (re)started from the foreground: Android blocks background starts.
        if (AutoPrefs.cfg.value.anyOn) AutomationService.start(this)
        setContent { SammyTheme { App() } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val d = intent.data
        if (d != null && d.scheme == "sammybuds" && d.host == "spotify") MainScope().launch {
            val msg = SpotifyApi.finishLogin(applicationContext, d)
            android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (engine.state.value.link == Link.CONNECTED) MainScope().launch { engine.refreshBattery() }
    }
}

internal enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    SOUND("Sound", Icons.Rounded.GraphicEq),
    AI("Sammy", Icons.Rounded.AutoAwesome),
    BUDS("Buds", Icons.Rounded.Headphones),
}

/** Opens Settings from anywhere. */
internal val LocalOpenSettings = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
private fun App() {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var settings by rememberSaveable { mutableStateOf(false) }
    BackHandler(settings || tab != Tab.HOME) { if (settings) settings = false else tab = Tab.HOME }
    CompositionLocalProvider(LocalOpenSettings provides { settings = true }) {
        Box(Modifier.fillMaxSize().background(Ink)) {
            AnimatedContent(tab, transitionSpec = {
                val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                (slideInHorizontally(springDefault()) { it / 6 * dir } + fadeIn(tween(220))) togetherWith fadeOut(tween(100))
            }, label = "tab") { t -> Page { when (t) {
                Tab.HOME -> HomeScreen { tab = it }
                Tab.SOUND -> SoundScreen()
                Tab.AI -> AiScreen()
                Tab.BUDS -> BudsScreen()
            } } }
            // Fade the content out under the bar
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(110.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))))
            BottomBar(tab, { tab = it }, Modifier.align(Alignment.BottomCenter))
            AnimatedVisibility(settings, enter = slideInHorizontally(springDefault()) { it } + fadeIn(),
                exit = slideOutHorizontally(tween(220)) { it } + fadeOut(tween(220))) {
                Box(Modifier.fillMaxSize().background(Ink)) { Page(bottom = 40.dp) { SettingsScreen { settings = false } } }
            }
        }
    }
}

@Composable
private fun Page(bottom: androidx.compose.ui.unit.Dp = 120.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(top = 8.dp, bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )

/** Floating pill bar; the active tab grows to show its label. */
@Composable
private fun BottomBar(tab: Tab, onPick: (Tab) -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.glass(CircleShape).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Tab.entries.forEach { t ->
                val on = t == tab
                val bg by animateColorAsState(if (on) Volt else Color.Transparent, springDefault(), label = "tabbg")
                val pad by animateDpAsState(if (on) 18.dp else 14.dp, springDefault(), label = "tabpad")
                Row(Modifier.height(52.dp).clip(CircleShape).background(bg).press(!on, HapticFeedbackType.TextHandleMove) { onPick(t) }.padding(horizontal = pad),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(t.icon, t.label, tint = if (on) Ink else Mid, modifier = Modifier.size(24.dp))
                    AnimatedVisibility(on) {
                        Text(t.label, color = Ink, style = Type.title.copy(fontSize = 15.sp), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

/** Big condensed title, live-link pill and the settings gear. */
@Composable
internal fun ScreenHeader(title: String, back: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val open = LocalOpenSettings.current
    val s by budsState()
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        back?.let {
            Box(Modifier.size(48.dp).clip(CircleShape).background(Panel2).press(onClick = it), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.ArrowBack, "Back", tint = Hi)
            }
            Spacer(Modifier.width(14.dp))
        }
        Text(title, Modifier.weight(1f), color = Hi, style = Type.display.copy(fontSize = 44.sp, lineHeight = 44.sp))
        if (back == null) {
            val (c, t) = when (s.link) { Link.CONNECTED -> Volt to "Live"; Link.CONNECTING -> Ice to "Linking"; Link.DISCONNECTED -> Ember to "Connect" }
            val dot by animateColorAsState(c, label = "dot")
            Row(Modifier.height(40.dp).clip(CircleShape).background(Panel2).press(s.link == Link.DISCONNECTED) { ctx.engine.connect() }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Dot(dot); Spacer(Modifier.width(8.dp)); Text(t, color = Hi, style = Type.small.copy(fontWeight = FontWeight.Bold))
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(40.dp).clip(CircleShape).background(Panel2).press(onClick = open), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Settings, "Settings", tint = Hi, modifier = Modifier.size(20.dp))
            }
        }
    }
}
