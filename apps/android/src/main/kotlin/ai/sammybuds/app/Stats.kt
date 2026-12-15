package ai.sammybuds.app

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Local-only usage stats: minutes the buds were in your ears per day. Stored on the phone, never sent anywhere. */
object Stats {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("stats", Context.MODE_PRIVATE)
    private fun day(offset: Int = 0) = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(System.currentTimeMillis() - offset * 86_400_000L))
    fun addWear(ctx: Context, ms: Long) { val p = prefs(ctx); val k = "w" + day(); p.edit().putLong(k, p.getLong(k, 0) + ms).apply() }
    fun wearMinutes(ctx: Context, daysAgo: Int = 0): Int = (prefs(ctx).getLong("w" + day(daysAgo), 0) / 60_000).toInt()
    fun week(ctx: Context): List<Int> = (6 downTo 0).map { wearMinutes(ctx, it) }
    /** Every recorded day, newest first: (yyyyMMdd, minutes). */
    fun all(ctx: Context): List<Pair<String, Int>> = prefs(ctx).all.filterKeys { it.startsWith("w") && it.length == 9 }
        .map { it.key.substring(1) to ((it.value as? Long ?: 0L) / 60_000).toInt() }.sortedByDescending { it.first }
    fun label(d: String): String = runCatching { SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(SimpleDateFormat("yyyyMMdd", Locale.US).parse(d)!!) }.getOrDefault(d)
    fun fmt(min: Int) = if (min >= 60) "${min / 60}h ${min % 60}m" else "${min}m"
}
