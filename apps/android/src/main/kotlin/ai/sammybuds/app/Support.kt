package ai.sammybuds.app

import ai.sammybuds.protocol.BatteryState
import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SammyApp : Application() {
    val engine by lazy { BudsEngine(this) }
}

val Context.engine get() = (applicationContext as SammyApp).engine

fun timeAgo(at: Long): String {
    val s = (System.currentTimeMillis() - at) / 1000
    return when { s < 5 -> "live"; s < 60 -> "${s}s ago"; s < 3600 -> "${s / 60} min ago"; else -> SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(at)) }
}

/** Bounded in-memory protocol log (no addresses or names) and per-command latency. */
class DiagnosticsLog {
    private val lines = ArrayDeque<String>()
    private val lat = HashMap<Int, MutableList<Double>>()
    @Synchronized fun add(s: String) {
        lines.addFirst(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "  " + s)
        while (lines.size > 200) lines.removeLast()
    }
    @Synchronized fun latency(cmd: Int, ms: Double) { lat.getOrPut(cmd) { mutableListOf() }.apply { add(ms); if (size > 50) removeAt(0) } }
    @Synchronized fun snapshot(): List<String> = lines.toList()
    @Synchronized fun latencySummary(): List<String> = lat.toSortedMap().map { (c, v) ->
        val s = v.sorted(); "0x%04X  n=%d  median %.0f ms  max %.0f ms".format(c, s.size, s[s.size / 2], s.last())
    }
}

/**
 * Battery observations and connect/disconnect events with the phone's last known location.
 * Stored only on this phone; the user can clear it. Location is read once per event, never tracked.
 */
class DeviceHistory(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("history", Context.MODE_PRIVATE)
    var locationEnabled: Boolean
        get() = prefs.getBoolean("loc", false)
        set(v) = prefs.edit().putBoolean("loc", v).apply()

    private fun list(key: String) = JSONArray(prefs.getString(key, "[]"))
    private fun append(key: String, o: JSONObject, max: Int) {
        val a = list(key); a.put(o)
        val trimmed = JSONArray(); for (i in maxOf(0, a.length() - max) until a.length()) trimmed.put(a.get(i))
        prefs.edit().putString(key, trimmed.toString()).apply()
    }

    fun battery(b: BatteryState) {
        val last = list("battery").let { if (it.length() > 0) it.getJSONObject(it.length() - 1) else null }
        if (last != null && System.currentTimeMillis() - last.getLong("t") < 10 * 60_000) return   // at most every 10 min
        append("battery", JSONObject().put("t", System.currentTimeMillis())
            .put("l", b.left?.percent ?: -1).put("r", b.right?.percent ?: -1).put("c", b.case?.percent ?: -1), 500)
    }

    fun event(kind: String) {
        val o = JSONObject().put("t", System.currentTimeMillis()).put("kind", kind)
        lastLocation()?.let { o.put("lat", it.latitude).put("lon", it.longitude).put("acc", it.accuracy.toDouble()).put("fixAt", it.time) }
        append("events", o, 200)
    }

    @SuppressLint("MissingPermission")
    private fun lastLocation(): Location? {
        if (!locationEnabled) return null
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }

    fun events(): List<JSONObject> = list("events").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.reversed() }
    fun batteryHistory(): List<JSONObject> = list("battery").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.reversed() }
    fun clear() = prefs.edit().remove("events").remove("battery").apply()
}
