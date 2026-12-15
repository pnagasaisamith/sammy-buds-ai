package ai.sammybuds.protocol

/**
 * realme Buds T310 (product id 063C12) device model. Every command here is either
 * read-verified or write+read-back verified on firmware 1.1.0.45, see docs/T310_CAPABILITY_MATRIX.md.
 * Nothing outside [T310Command] can be sent: the UI and the AI layer only build typed commands.
 */
object T310 {
    const val PRODUCT_ID = "063C12"
    const val SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"
    const val VENDOR_UUID = "0000079A-D102-11E1-9B23-00025B00A5A5"
    val EQ_FREQS_HZ = intArrayOf(50, 250, 1000, 4000, 8000, 16000)
    const val EQ_MIN_DB = -6
    const val EQ_MAX_DB = 6
    const val MAX_CUSTOM_EQ = 3
}

/**
 * Wire values for 0x0404 01 01 <v>. Deep/Medium/Light come from realme Link 5.8.811's own T310 config
 * (assets/headsetRusConfig, modelId 063C12: ITEM_DEEP/MEDIUM/LIGHT_REDUCTION) and its TL mapping
 * (deep -> 0x08, medium -> 0x10, light -> 0x04). Deep is the strongest the firmware offers.
 */
enum class NoiseMode(val wire: Int, val label: String, val isAnc: Boolean = false) {
    OFF(0x01, "Off"), TRANSPARENCY(0x02, "Transparency"),
    ANC(0x08, "Noise cancelling", true), ANC_MEDIUM(0x10, "Noise cancelling (medium)", true), ANC_LIGHT(0x04, "Noise cancelling (light)", true);
    companion object { fun of(wire: Int) = entries.firstOrNull { it.wire == wire } }
}

/** What the hold gesture cycles through: a bit set of noise wire values (realme allows these four). */
enum class HoldCycle(val mask: Int, val label: String) {
    AWARE_ANC(0x0A, "Aware ↔ ANC"), OFF_ANC(0x09, "Off ↔ ANC"), OFF_AWARE(0x03, "Off ↔ Aware"), ALL(0x0B, "Off → Aware → ANC");
    companion object { fun of(mask: Int) = entries.firstOrNull { it.mask == mask } }
}

/** Gesture function codes and the options realme Link offers per action on the T310. */
object GestureFn {
    const val OFF = 0; const val PLAY_PAUSE = 1; const val ASSISTANT = 3; const val PREV = 5; const val NEXT = 6
    const val NOISE_CYCLE = 8; const val VOL_UP = 0x0B; const val VOL_DOWN = 0x0C; const val GAME = 0x11
    val LABELS = mapOf(OFF to "Off", PLAY_PAUSE to "Play / pause", ASSISTANT to "Voice assistant", PREV to "Previous track",
        NEXT to "Next track", NOISE_CYCLE to "Noise-control cycle", VOL_UP to "Volume up", VOL_DOWN to "Volume down", GAME to "Game mode")
    /** action code -> allowed functions (realme Link headsetRusConfig for 063C12). */
    val ALLOWED = mapOf(
        2 to listOf(PLAY_PAUSE, NEXT, ASSISTANT, OFF),
        3 to listOf(PREV, NEXT, VOL_UP, VOL_DOWN, ASSISTANT, GAME, OFF),
        4 to listOf(NOISE_CYCLE, ASSISTANT, GAME, OFF),
    )
}

enum class EqPreset(val id: Int, val label: String) {
    NATURE_BALANCE(0, "Nature Balance"), BASS_BOOST(1, "Bass Boost"), CLEAR_VOCALS(2, "Clear Vocals"), CLEAR_BASS(3, "Clear Bass");
    companion object { fun of(id: Int) = entries.firstOrNull { it.id == id } }
}

/** Switches written and read back on the T310. Dual connection is read-only in the app by design. */
enum class Switch(val id: Int, val label: String, val writable: Boolean = true) {
    GAME_MODE(0x06, "Game mode (low latency)"),
    VOICE_ENHANCE(0x09, "Voice enhancement"),
    WIND_REDUCTION(0x1A, "Wind-noise reduction"),
    SPATIAL_3D(0x1B, "3D audio"),
    DYNAMIC_BASS(0x1D, "Dynamic bass"),
    DUAL_CONNECTION(0x11, "Dual connection", writable = false);
    companion object { fun of(id: Int) = entries.firstOrNull { it.id == id } }
}

/** The complete set of frames the app can send. */
sealed class T310Command(val cmd: Int, val payload: ByteArray = ByteArray(0)) {
    data object Bitmap : T310Command(0x0100)
    data object ProductId : T310Command(0x0103)
    data object Firmware : T310Command(0x0105)
    data object Battery : T310Command(0x0106)
    data object Gestures : T310Command(0x0108)
    data object Wear : T310Command(0x0109)
    data object GetNoise : T310Command(0x010C, byteArrayOf(1, 1))
    data object GetHoldCycle : T310Command(0x010C, byteArrayOf(2, 1))
    class GetSwitches(ids: List<Switch>) : T310Command(0x010D, byteArrayOf(ids.size.toByte()) + ids.map { it.id.toByte() })
    data object GetEq : T310Command(0x010F)
    data object DualList : T310Command(0x0112)
    data object Codec : T310Command(0x0114)
    data object CustomEqList : T310Command(0x0122)
    data object DynamicBands : T310Command(0x012C)
    data object EventCodes : T310Command(0x0200)
    class Subscribe(codes: List<Int>) : T310Command(0x0205, byteArrayOf(codes.size.toByte()) + codes.map { it.toByte() })
    class SetNoise(mode: NoiseMode) : T310Command(0x0404, byteArrayOf(1, 1, mode.wire.toByte()))
    class SelectEq(id: Int) : T310Command(0x0406, byteArrayOf(id.toByte())) { init { require(id in 0..6) } }
    class SetSwitch(sw: Switch, on: Boolean) : T310Command(0x0403, byteArrayOf(sw.id.toByte(), if (on) 1 else 0)) {
        init { require(sw.writable) { "${sw.label} is not writable from the app" } }
    }
    class SetHoldCycle(c: HoldCycle) : T310Command(0x0404, byteArrayOf(2, 1, c.mask.toByte()))
    /** 0x0401: <count> then 4-byte entries in the same layout 0x0108 returns. Only realme-allowed functions. */
    class SetGestures(entries: List<Gesture>) : T310Command(0x0401, byteArrayOf(entries.size.toByte()) + entries.flatMap {
        require(it.fn in (GestureFn.ALLOWED[it.act] ?: emptyList())) { "function ${it.fn} not allowed for action ${it.act}" }
        listOf(it.side.toByte(), it.b1.toByte(), it.act.toByte(), it.fn.toByte())
    })
    /** 0x0400: play the find-my-buds tone (loud). */
    /** 0x041B: <min -5> <max 5> <level> <band 1..3> (realme Link setBassEngineValue). Read back with 0x012C. */
    class SetDynamicBand(band: Int, level: Int) : T310Command(0x041B, byteArrayOf(-5, 5, level.toByte(), band.toByte())) {
        init { require(band in 1..3) { "band $band" }; require(level in -5..5) { "level $level" } }
    }
    class FindBuds(on: Boolean) : T310Command(0x0400, byteArrayOf(if (on) 1 else 0))
    class FitTest(start: Boolean) : T310Command(0x0405, byteArrayOf(if (start) 1 else 0))
    class CreateCustomEq(name: String, gains: IntArray) : T310Command(0x0418, customEq(1, 0, name, gains))
    class DeleteCustomEq(id: Int, name: String) : T310Command(0x0418, customEq(3, id, name, IntArray(6)))

    val isWrite get() = cmd and 0xFF00 == 0x0400

    companion object {
        fun customEq(action: Int, id: Int, name: String, gains: IntArray): ByteArray {
            val n = name.toByteArray(Charsets.UTF_8)
            require(n.size in 1..20) { "name must be 1..20 bytes" }
            require(gains.size == 6 && gains.all { it in T310.EQ_MIN_DB..T310.EQ_MAX_DB })
            var b = byteArrayOf(action.toByte(), T310.EQ_MIN_DB.toByte(), T310.EQ_MAX_DB.toByte(), id.toByte(), n.size.toByte()) + n + byteArrayOf(6)
            for (i in 0 until 6) {
                val f = T310.EQ_FREQS_HZ[i]
                b += byteArrayOf((f and 0xFF).toByte(), (f ushr 8).toByte(), gains[i].toByte())
            }
            return b
        }
    }
}

// ---------------- decoded state ----------------

data class Level(val percent: Int, val charging: Boolean)
data class BatteryState(val left: Level?, val right: Level?, val case: Level?)
enum class WearState { IN_EAR, OUT_OF_EAR, IN_CASE, UNKNOWN }
data class Gesture(val bud: String, val action: String, val function: String, val fn: Int,
                   val side: Int = 0, val b1: Int = 0, val act: Int = 0)
data class CustomEq(val id: Int, val name: String, val selected: Boolean, val bands: List<Pair<Int, Int>>)
data class DualDevice(val connected: Boolean, val thisHost: Boolean, val name: String)

/** Thrown for a reply whose status byte is not 00. */
class DeviceRefused(val cmd: Int, val status: Int) :
    Exception("0x%04X refused, status 0x%02X%s".format(cmd, status, if (status == 0x0E) " (no bud in an ear)" else ""))

object Decode {
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun ok(cmd: Int, p: ByteArray): ByteArray {
        if (p.isEmpty()) throw IllegalArgumentException("empty reply to 0x%04X".format(cmd))
        if (p[0].toInt() != 0) throw DeviceRefused(cmd, u(p, 0))
        return p
    }

    fun productId(p: ByteArray) = ok(0x0103, p).let { "%02X%02X%02X".format(u(it, 3), u(it, 2), u(it, 1)) }

    fun firmware(p: ByteArray): String =
        String(ok(0x0105, p), 2, p.size - 2, Charsets.UTF_8).split(',').filter { '.' in it }.distinct().joinToString(" / ")

    /** Level 0 means "unknown" (lid closed) and is reported as null, never as 0 %. */
    fun battery(p: ByteArray, hasStatus: Boolean = true): BatteryState {
        val d = if (hasStatus) ok(0x0106, p).copyOfRange(1, p.size) else p
        var l: Level? = null; var r: Level? = null; var c: Level? = null
        for (i in 0 until u(d, 0)) {
            val part = u(d, 1 + 2 * i); val raw = u(d, 2 + 2 * i)
            val lv = if (raw and 0x7F == 0) null else Level(raw and 0x7F, raw and 0x80 != 0)
            when (part) { 1 -> l = lv; 2 -> r = lv; 3 -> c = lv }
        }
        return BatteryState(l, r, c)
    }

    fun wear(p: ByteArray, hasStatus: Boolean = true): Map<String, WearState> {
        val d = if (hasStatus) ok(0x0109, p).copyOfRange(1, p.size) else p
        return (0 until u(d, 0)).associate { i ->
            val side = when (u(d, 1 + 2 * i)) { 1 -> "left"; 2 -> "right"; else -> "case" }
            side to when (u(d, 2 + 2 * i) and 0x07) {
                3, 7 -> WearState.IN_EAR; 1, 5 -> WearState.OUT_OF_EAR; 0, 4 -> WearState.IN_CASE; else -> WearState.UNKNOWN
            }
        }
    }

    fun noise(p: ByteArray): Int {
        val d = ok(0x010C, p)
        require(d.size >= 4 && u(d, 1) == 1 && u(d, 2) == 1) { "not a mode reply: ${d.toHex()}" }
        var v = 0
        for (i in 3 until d.size) v = v or (u(d, i) shl (8 * (i - 3)))
        return v
    }

    fun holdCycle(p: ByteArray): Int {
        val d = ok(0x010C, p)
        require(d.size >= 4 && u(d, 1) == 2) { "not a hold-cycle reply: ${d.toHex()}" }
        return u(d, 3)
    }

    fun switches(p: ByteArray): Map<Int, Boolean> = ok(0x010D, p).let { d -> (0 until u(d, 1)).associate { u(d, 2 + 2 * it) to (u(d, 3 + 2 * it) != 0) } }

    fun eq(p: ByteArray) = u(ok(0x010F, p), 1)

    fun customEqList(p: ByteArray): List<CustomEq> {
        val d = ok(0x0122, p)
        var i = 2
        return List(u(d, 1)) {
            val selected = u(d, i) != 0; val id = u(d, i + 3); val nl = u(d, i + 4)
            val name = String(d, i + 5, nl, Charsets.UTF_8)
            i += 5 + nl
            val n = u(d, i); i++
            val bands = List(n) { k -> ((u(d, i + 3 * k)) or (u(d, i + 3 * k + 1) shl 8)) to d[i + 3 * k + 2].toInt() }
            i += 3 * n
            CustomEq(id, name, selected, bands)
        }
    }

    /** 0x012C: <count> then per band <min> <max> <level s8> <band>. Returns band -> level. */
    fun dynamicBands(p: ByteArray): Map<Int, Int> = ok(0x012C, p).let { d -> (0 until u(d, 1)).associate { u(d, 2 + 4 * it + 3) to d[2 + 4 * it + 2].toInt() } }

    fun gestures(p: ByteArray): List<Gesture> {
        val d = ok(0x0108, p)
        val acts = mapOf(1 to "Single tap", 2 to "Double tap", 3 to "Triple tap", 4 to "Hold", 5 to "Slide", 6 to "Long hold")
        val fns = mapOf(0 to "None", 1 to "Play / pause", 3 to "Voice assistant", 5 to "Previous track", 6 to "Next track",
            7 to "Volume", 8 to "Noise-control cycle", 0x0B to "Volume up", 0x0C to "Volume down", 0x11 to "Game mode",
            0x1C to "Decline call", 0x1D to "Answer / end call")
        return List(u(d, 1)) { k ->
            val o = 2 + 4 * k
            Gesture(when (u(d, o)) { 1 -> "Left"; 2 -> "Right"; else -> "Both" }, acts[u(d, o + 2)] ?: "Action ${u(d, o + 2)}",
                fns[u(d, o + 3)] ?: "Function 0x%02X".format(u(d, o + 3)), u(d, o + 3), u(d, o), u(d, o + 1), u(d, o + 2))
        }
    }

    fun dualList(p: ByteArray): List<DualDevice> {
        val d = ok(0x0112, p)
        var i = 2
        return List(u(d, 1)) {
            val len = u(d, i + 6); val state = u(d, i + 7); val flags = u(d, i + 8); val nl = u(d, i + 9)
            val name = String(d, i + 10, nl, Charsets.UTF_8)
            i += 7 + len
            DualDevice(state == 2, flags and 1 != 0, name)
        }
    }

    fun codec(p: ByteArray) = when (u(ok(0x0114, p), 1)) { 1 -> "SBC"; 2 -> "AAC"; 3 -> "LDAC"; else -> "Codec ${u(p, 1)}" }

    fun bitmap(p: ByteArray): Set<Int> = ok(0x0100, p).let { d -> (0 until (d.size - 1) * 8).filter { u(d, 1 + it / 8) shr (it % 8) and 1 == 1 }.toSet() }
}

/** Pushes from the buds (0x0204, payload[0] = event code). Seq is not reliable for recognising them. */
sealed class BudsEvent {
    data class Battery(val state: BatteryState) : BudsEvent()
    data class Wear(val state: Map<String, WearState>) : BudsEvent()
    data class Noise(val wire: Int) : BudsEvent()
    data class FitResult(val left: String?, val right: String?) : BudsEvent()
    data class GameMode(val on: Boolean) : BudsEvent()
    data class Raw(val packet: Packet) : BudsEvent()

    companion object {
        fun parse(p: Packet): BudsEvent? {
            if (p.cmd != 0x0204 || p.payload.isEmpty()) return null
            val d = p.payload.copyOfRange(1, p.payload.size)
            return runCatching {
                when (p.payload[0].toInt() and 0xFF) {
                    0x01 -> Battery(Decode.battery(d, hasStatus = false))
                    0x02 -> Wear(Decode.wear(d, hasStatus = false))
                    0x03 -> if (d.size >= 3 && d[0].toInt() == 1 && d[1].toInt() == 1) Noise(d[2].toInt() and 0xFF) else Raw(p)
                    0x04 -> {
                        val m = mapOf(1 to "Good", 0 to "Average", 6 to "Poor")
                        var l: String? = null; var r: String? = null
                        for (i in 0 until d.size - 1 step 2) {
                            val s = m[d[i + 1].toInt() and 0xFF] ?: "Error ${d[i + 1]}"
                            if (d[i].toInt() == 1) l = s else if (d[i].toInt() == 2) r = s
                        }
                        FitResult(l, r)
                    }
                    0x05 -> GameMode(d.last().toInt() != 0)
                    else -> Raw(p)
                }
            }.getOrElse { Raw(p) }
        }
    }
}
