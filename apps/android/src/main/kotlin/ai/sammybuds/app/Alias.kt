package ai.sammybuds.app

import android.content.Context
import org.json.JSONObject

/** Learns from your corrections: if Sammy mishears a name and you repeat it, the next mishearing is fixed automatically. Stored on the phone. */
object Alias {
    private val seed = mapOf("saya" to "saiyaara", "sayara" to "saiyaara", "sayyara" to "saiyaara", "saiyara" to "saiyaara", "saiyaar" to "saiyaara", "saiyar" to "saiyaara", "sayar" to "saiyaara")
    private val learned = mutableMapOf<String, String>()
    private var lastQ = ""; private var lastAt = 0L
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("alias", Context.MODE_PRIVATE)

    fun load(ctx: Context) { runCatching { JSONObject(prefs(ctx).getString("m", "{}")!!).let { j -> j.keys().forEach { learned[it] = j.getString(it) } } } }

    /** Replaces known mishearings, word by word. */
    fun apply(q: String): String = q.split(" ").joinToString(" ") { w -> learned[w] ?: seed[w] ?: w }

    private fun dist(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) { 0 } }
        for (i in 0..a.length) d[i][0] = i; for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        return d[a.length][b.length]
    }

    /** Call with each song request. A near-identical repeat within 2 minutes is treated as "you misheard me" and remembered. */
    fun note(ctx: Context, q: String) {
        val now = System.currentTimeMillis(); val n = q.lowercase().trim()
        if (lastQ.isNotEmpty() && now - lastAt < 120_000 && n != lastQ && dist(lastQ, n) <= maxOf(3, n.length / 2) && lastQ.length >= 3) {
            learned[lastQ] = n
            prefs(ctx).edit().putString("m", JSONObject(learned as Map<*, *>).toString()).apply()
            Auto.log("Learned: \"$lastQ\" means \"$n\"")
        }
        lastQ = n; lastAt = now
    }
}
