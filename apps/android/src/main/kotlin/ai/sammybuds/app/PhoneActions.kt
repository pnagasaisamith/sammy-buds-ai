package ai.sammybuds.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import kotlinx.coroutines.launch

/** Typed phone actions Sammy can run by voice or chat. Each one is a fixed, approved operation; nothing free-form. */
object PhoneActions {
    @Volatile private var torchOn = false

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").trim()

    /** Opens an installed app by the name you say ("open whatsapp"). */
    fun open(ctx: Context, spoken: String): String {
        val q = norm(spoken); if (q.isEmpty()) return "Which app?"
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        fun score(l: String): Int { val x = norm(l); return when { x == q -> 3; x.startsWith(q) -> 2; x.contains(q) -> 1; else -> 0 } }
        val hit = apps.map { it to pm.getApplicationLabel(it.activityInfo.applicationInfo).toString() }.filter { score(it.second) > 0 }.maxByOrNull { score(it.second) }
            ?: return "I couldn't find an app called $spoken."
        val i = pm.getLaunchIntentForPackage(hit.first.activityInfo.packageName) ?: return "I can't open ${hit.second}."
        return if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) "Opening ${hit.second}." else "Android blocked opening ${hit.second}."
    }

    /** "up", "down", "mute" or a percentage 0-100, on the media volume (what the buds play). */
    fun volume(ctx: Context, how: String): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val target = when {
            how == "up" -> cur + (max / 5).coerceAtLeast(1)
            how == "down" -> cur - (max / 5).coerceAtLeast(1)
            how == "mute" -> 0
            how.toIntOrNull() != null -> how.toInt().coerceIn(0, 100) * max / 100
            else -> return "Say volume up, down, mute or a number."
        }.coerceIn(0, max)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        return "Volume ${target * 100 / max} percent."
    }

    fun torch(ctx: Context, on: Boolean?): String {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return "This phone has no flashlight."
        val want = on ?: !torchOn
        return runCatching { cm.setTorchMode(id, want); torchOn = want; if (want) "Flashlight on." else "Flashlight off." }.getOrElse { "I couldn't switch the flashlight." }
    }

    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var sleepJob: kotlinx.coroutines.Job? = null

    /** Sleep timer: after N minutes the music volume fades out over 30 s, playback pauses, and your volume is put back. */
    fun sleepTimer(ctx: Context, minutes: Int): String {
        sleepJob?.cancel()
        if (minutes == 0) return "Sleep timer cancelled."
        if (minutes !in 1..480) return "Pick a sleep timer between 1 minute and 8 hours."
        val app = ctx.applicationContext
        sleepJob = bg.launch {
            kotlinx.coroutines.delay(minutes * 60_000L)
            val am = app.getSystemService(AudioManager::class.java)
            val start = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            for (v in start - 1 downTo 0) { am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); kotlinx.coroutines.delay(30_000L / start.coerceAtLeast(1)) }
            Media.pause(app); kotlinx.coroutines.delay(800)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, start, 0)
            Auto.log("Sleep timer: music faded out and paused")
        }
        return "Sleep timer set. Music fades out in $minutes minutes."
    }

    /** Small on-phone facts and memory. Nothing here leaves the phone. */
    fun info(ctx: Context, kind: String): String = when (kind) {
        "time" -> java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date()).let { "It's $it." }
        "date" -> java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale.getDefault()).format(java.util.Date()).let { "It's $it." }
        "song" -> Media.now.value?.takeIf { it.title != "Unknown" }?.let { "This is ${it.title}${if (it.artist.isNotBlank()) " by ${it.artist}" else ""}." } ?: "I can't tell what's playing."
        else -> "I don't know that one."
    }
    fun remember(ctx: Context, text: String): String {
        val p = ctx.getSharedPreferences("notes", Context.MODE_PRIVATE)
        val list = (p.getString("n", "") ?: "").split("\u001f").filter { it.isNotBlank() } + text
        p.edit().putString("n", list.takeLast(30).joinToString("\u001f")).apply(); return "Okay, I'll remember: $text."
    }
    fun recall(ctx: Context): String {
        val list = (ctx.getSharedPreferences("notes", Context.MODE_PRIVATE).getString("n", "") ?: "").split("\u001f").filter { it.isNotBlank() }
        return if (list.isEmpty()) "You haven't asked me to remember anything." else "You asked me to remember: " + list.takeLast(5).joinToString(". ") + "."
    }
    fun remind(ctx: Context, minutes: Int, msg: String): String {
        if (minutes !in 1..720) return "Pick a reminder between 1 minute and 12 hours."
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60).putExtra(AlarmClock.EXTRA_MESSAGE, msg.take(60))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { ctx.startActivity(i) }.isSuccess) "I'll remind you to $msg in $minutes minute${if (minutes == 1) "" else "s"}." else "I couldn't set the reminder."
    }

    fun timer(ctx: Context, minutes: Int): String {
        if (minutes !in 1..720) return "Pick a timer between 1 minute and 12 hours."
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { ctx.startActivity(i) }.isSuccess) "Timer set for $minutes minute${if (minutes == 1) "" else "s"}." else "I couldn't set the timer."
    }
}
