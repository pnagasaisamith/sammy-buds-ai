package ai.sammybuds.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import java.util.Calendar
import kotlin.random.Random

/** A bag of small, safe, on-phone skills. Each is a fixed operation (nothing free-form, nothing sent anywhere). */
object Skills {
    @Volatile var lastSaid = ""
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("places", Context.MODE_PRIVATE)
    private fun has(t: String, vararg w: String) = w.any { t.contains(it) }
    private val moods = mapOf("chill" to "chill", "relax" to "relaxing", "relaxing" to "relaxing", "workout" to "workout", "gym" to "workout", "focus" to "focus", "study" to "lofi study",
        "sleep" to "sleep", "party" to "party", "romantic" to "romantic", "sad" to "sad", "happy" to "happy", "road trip" to "road trip", "driving" to "driving", "morning" to "morning")

    fun parse(t: String): Pair<BudAction, String>? {
        Regex("""^(?:play|put on|give me)(?: me)? (?:something|some|a|any)? ?(chill|relax|relaxing|workout|gym|focus|study|sleep|party|romantic|sad|happy|road trip|driving|morning)(?: music| songs| playlist| vibes?)?$""").find(t)?.let {
            return BudAction.Play((moods[it.groupValues[1]] ?: it.groupValues[1]) + " playlist") to "Playing something ${it.groupValues[1]}."
        }
        Regex("""^(?:set|save) (home|work|office) (?:to|as|is|address(?: to)?) (.+)$""").find(t)?.let { return BudAction.Skill("setplace", it.groupValues[1] + "|" + it.groupValues[2]) to "Saved." }
        Regex("""^(?:take me|navigate|drive|go|directions?)(?: me)?(?: to)? (home|work|office)$""").find(t)?.let { return BudAction.Skill("goplace", it.groupValues[1]) to "Starting." }
        Regex("""^(?:set|wake me)(?: an?)?(?: alarm)?(?: for| at)? (\d{1,2})(?::(\d{2}))? ?(am|pm|a m|p m)?$""").find(t)?.let { return BudAction.Skill("alarm", it.groupValues[1] + "|" + it.groupValues[2] + "|" + it.groupValues[3]) to "Alarm." }
        Regex("""^(?:search|google|look up|search for|search the web for) (.+)$""").find(t)?.let { return BudAction.Skill("web", it.groupValues[1]) to "Searching." }
        Regex("""^(?:play|search|find) (.+?) (?:on|in) youtube$""").find(t)?.let { return BudAction.Skill("youtube", it.groupValues[1]) to "Opening YouTube." }
        Regex("""^(?:text|message|whatsapp|sms) ([a-z ]+?) (?:saying|that says|that|say) (.+)$""").find(t)?.let { return BudAction.Skill("text", it.groupValues[1].trim() + "|" + it.groupValues[2]) to "Drafting." }
        Regex("""^(?:what is|what's|calculate|how much is)? ?(\d+(?:\.\d+)?) ?(plus|minus|times|multiplied by|x|into|divided by|over|percent of|% of) ?(\d+(?:\.\d+)?)$""").find(t)?.let { return BudAction.Skill("calc", it.groupValues[1] + "|" + it.groupValues[2] + "|" + it.groupValues[3]) to "Calculating." }
        val simple = mapOf(
            Regex("^(?:mute|silence|mute (?:the )?(?:volume|music|phone))$") to "mute",
            Regex("^(?:max(?:imum)? volume|full volume|volume (?:to )?max)$") to "maxvol",
            Regex("^(?:phone battery|how much battery (?:does my phone have|is left)|what(?:'s| is) my phone battery|is my phone charging)$") to "phonebat",
            Regex("^(?:open )?(?:the )?camera$") to "camera",
            Regex("^(?:take a )?(?:photo|picture|selfie)$") to "camera",
            Regex("^(?:open )?(?:bluetooth settings|bluetooth)$") to "btset",
            Regex("^(?:open )?(?:wifi|wi-fi) settings$") to "wifiset",
            Regex("^(?:open )?settings$") to "set",
            Regex("^(?:show|open) (?:my )?alarms$") to "alarms",
            Regex("^(?:toss|flip) a coin$") to "coin",
            Regex("^(?:roll|throw) (?:a )?(?:dice|die)$") to "dice",
            Regex("^(?:pick|give me) a (?:random )?number(?: between 1 and 100)?$") to "rand",
            Regex("^tell me a joke$") to "joke",
            Regex("^(?:repeat that|say that again|what did you say)$") to "repeat",
            Regex("^(?:good morning|morning sammy|brief me|my briefing)$") to "morning",
            Regex("^(?:good night|goodnight|i(?:'m| am) going to (?:sleep|bed))$") to "night",
            Regex("^(?:how long have i (?:listened|been listening)|my listening time|listening time)$") to "listened",
            Regex("^(?:i(?:'m| am) (?:going )?(?:running|jogging|cycling|riding|biking))$") to "ride",
            Regex("^(?:focus mode|i need to focus|let me focus|quiet please)$") to "focus",
            Regex("^(?:i(?:'m| am) at the gym|gym mode|workout mode)$") to "gym",
            Regex("^(?:what can you do|help|what are your skills|list commands)$") to "help",
        )
        simple.entries.firstOrNull { it.key.matches(t) }?.let { return BudAction.Skill(it.value, "") to "Okay." }
        return null
    }

    fun run(ctx: Context, id: String, arg: String, engine: BudsEngine): String {
        fun go(i: Intent) = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        return when (id) {
            "mute" -> { am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 0, 0); "Muted." }
            "maxvol" -> { am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC), 0); "Maximum volume. Careful with your ears." }
            "phonebat" -> ctx.getSystemService(BatteryManager::class.java).let { b ->
                val pc = b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                val ch = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_STATUS, -1).let { it == BatteryManager.BATTERY_STATUS_CHARGING || it == BatteryManager.BATTERY_STATUS_FULL }
                "Your phone is at $pc percent${if (ch) " and charging" else ""}."
            }
            "camera" -> if (go(Intent(MediaStore.ACTION_IMAGE_CAPTURE))) "Opening the camera." else "I couldn't open the camera."
            "btset" -> if (go(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))) "Bluetooth settings." else "Couldn't open that."
            "wifiset" -> if (go(Intent(Settings.ACTION_WIFI_SETTINGS))) "Wi-Fi settings." else "Couldn't open that."
            "set" -> if (go(Intent(Settings.ACTION_SETTINGS))) "Settings." else "Couldn't open that."
            "alarms" -> if (go(Intent(AlarmClock.ACTION_SHOW_ALARMS))) "Your alarms." else "Couldn't open alarms."
            "coin" -> if (Random.nextBoolean()) "Heads." else "Tails."
            "dice" -> "You rolled a ${Random.nextInt(1, 7)}."
            "rand" -> "${Random.nextInt(1, 101)}."
            "joke" -> listOf("I told my phone I needed space. Now it just shows me storage full.", "Why did the earbud go to therapy? It had too many issues with the left and the right.",
                "I would tell you a Bluetooth joke, but you'd have to pair with it first.", "My battery and I have something in common: we both panic at twenty percent.").random()
            "repeat" -> lastSaid.ifBlank { "I haven't said anything yet." }
            "listened" -> "You've had your buds in for ${Stats.fmt(Stats.wearMinutes(ctx))} today, and ${Stats.fmt(Stats.week(ctx).sum())} this week."
            "morning" -> {
                val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val b = engine.state.value.battery?.value
                val bud = if (b != null) " Your buds are at ${b.left?.percent ?: "?"} and ${b.right?.percent ?: "?"} percent." else ""
                val pb = ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                (if (h < 12) "Good morning." else if (h < 17) "Good afternoon." else "Good evening.") + " " + PhoneActions.info(ctx, "time") + " " + PhoneActions.info(ctx, "date") + " Phone at $pb percent.$bud"
            }
            "night" -> PhoneActions.sleepTimer(ctx, 30) + " Good night."
            "ride" -> "Stay safe. Keep Aware mode on so you can hear traffic, and wear one bud on the road."
            "focus" -> { PhoneActions.torch(ctx, false); "Focus mode. Say 'noise cancelling on' for deep silence."; "Say noise cancelling on, and I'll give you deep silence." }
            "gym" -> "Gym mode. Say 'bass boost' for punchier sound."
            "setplace" -> arg.split("|").let { prefs(ctx).edit().putString(it[0].replace("office", "work"), it[1]).apply(); "Saved ${it[0]} as ${it[1]}." }
            "goplace" -> prefs(ctx).getString(arg.replace("office", "work"), null)?.let { Media.navigate(ctx, it); "Navigating $arg." } ?: "I don't have your $arg address. Say: set $arg to, and the place."
            "alarm" -> arg.split("|").let { p ->
                var hr = p[0].toInt(); val mn = p.getOrNull(1)?.toIntOrNull() ?: 0; val ap = p.getOrNull(2).orEmpty().replace(" ", "")
                if (ap == "pm" && hr < 12) hr += 12; if (ap == "am" && hr == 12) hr = 0
                if (hr > 23 || mn > 59) "That time doesn't look right." else if (go(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hr).putExtra(AlarmClock.EXTRA_MINUTES, mn).putExtra(AlarmClock.EXTRA_SKIP_UI, true)))
                    "Alarm set for %d:%02d.".format(hr, mn) else "I couldn't set the alarm."
            }
            "web" -> if (go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(arg))))) "Searching for $arg." else "Couldn't search."
            "youtube" -> if (go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(arg))))) "Opening YouTube for $arg." else "Couldn't open YouTube."
            "text" -> arg.split("|").let { p ->
                val hit = Contacts.find(ctx, p[0])
                if (hit == null) "I couldn't find ${p[0]} in your contacts."
                else if (go(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(hit.second))).putExtra("sms_body", p[1]))) "Message to ${hit.first} is ready. Tap send." else "I couldn't open messages."
            }
            "calc" -> arg.split("|").let { p ->
                val a = p[0].toDouble(); val b = p[2].toDouble()
                val v = when (p[1]) { "plus" -> a + b; "minus" -> a - b; "times", "multiplied by", "x", "into" -> a * b; "divided by", "over" -> if (b == 0.0) Double.NaN else a / b; else -> a * b / 100 }
                if (v.isNaN()) "I can't divide by zero." else "That's " + (if (v == Math.floor(v) && Math.abs(v) < 1e12) v.toLong().toString() else "%.2f".format(v)) + "."
            }
            "help" -> "I can play music, navigate, call, text, set alarms, timers and reminders, control volume, the flashlight, noise cancelling and EQ, find your buds, remember things, and more. Try: good morning."
            else -> "I don't know that skill."
        }
    }
}
