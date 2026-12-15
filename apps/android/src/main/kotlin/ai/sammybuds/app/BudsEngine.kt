package ai.sammybuds.app

import ai.sammybuds.protocol.BatteryState
import ai.sammybuds.protocol.BudsEvent
import ai.sammybuds.protocol.CustomEq
import ai.sammybuds.protocol.Decode
import ai.sammybuds.protocol.DeviceRefused
import ai.sammybuds.protocol.DualDevice
import ai.sammybuds.protocol.EqPreset
import ai.sammybuds.protocol.Frame
import ai.sammybuds.protocol.FrameParser
import ai.sammybuds.protocol.Gesture
import ai.sammybuds.protocol.HoldCycle
import ai.sammybuds.protocol.NoiseMode
import ai.sammybuds.protocol.Packet
import ai.sammybuds.protocol.Switch
import ai.sammybuds.protocol.T310
import ai.sammybuds.protocol.T310Command
import ai.sammybuds.protocol.WearState
import ai.sammybuds.protocol.toHex
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A reading with the time it was observed, so stale values are never shown as live. */
data class Observed<T>(val value: T, val at: Long = System.currentTimeMillis())

enum class Link { DISCONNECTED, CONNECTING, CONNECTED }

data class BudsState(
    val link: Link = Link.DISCONNECTED,
    val message: String = "Not connected",
    val deviceName: String? = null,
    val productId: String? = null,
    val firmware: String? = null,
    val battery: Observed<BatteryState>? = null,
    val wear: Observed<Map<String, WearState>>? = null,
    val noise: Observed<Int>? = null,
    val eq: Observed<Int>? = null,
    val switches: Observed<Map<Int, Boolean>>? = null,
    val customEqs: List<CustomEq> = emptyList(),
    val gestures: List<Gesture> = emptyList(),
    val codec: String? = null,
    val dual: List<DualDevice> = emptyList(),
    val dynamicBands: Map<Int, Int> = emptyMap(),
    val lastFit: BudsEvent.FitResult? = null,
    val connectedSince: Long? = null,
    val busy: Boolean = false,
    val holdCycle: Int? = null,
    val ringing: Boolean = false,
)

/**
 * Serialised control link to a realme Buds T310 over RFCOMM.
 * One request in flight at a time; replies matched on (cmd | 0x8000, seq); 2 s timeout;
 * pushes update state; every write is read back before the UI reports success.
 */
@SuppressLint("MissingPermission")
class BudsEngine(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(BudsState())
    val state: StateFlow<BudsState> = _state
    val log = DiagnosticsLog()
    val history = DeviceHistory(ctx)

    private var socket: BluetoothSocket? = null
    private val ioLock = Mutex()
    /** Writes run one at a time; taps made while one is running wait their turn instead of being dropped. */
    private val writeLock = Mutex()
    private val queued = java.util.concurrent.atomic.AtomicInteger(0)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Packet>>()
    private var seq = 0

    private fun adapter() = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    fun bondedT310(): BluetoothDevice? = adapter()?.bondedDevices?.firstOrNull { (it.name ?: "").contains("T310", ignoreCase = true) }

    fun connect() = scope.launch { connectNow() }

    /** Never throws: a missing permission becomes a message instead of a crash. */
    suspend fun connectNow(): Boolean = try { connectInner() } catch (e: SecurityException) {
        log.add("Permission missing: ${e.message}")
        _state.update { it.copy(link = Link.DISCONNECTED, message = "Allow \"Nearby devices\" for Sammy Buds AI in Android settings, then tap Connect") }
        false
    }

    // No cancelDiscovery(): Sammy never scans, and on Android 12+ that call needs BLUETOOTH_SCAN.
    private suspend fun connectInner(): Boolean = withContext(Dispatchers.IO) {
        if (_state.value.link == Link.CONNECTED) return@withContext true
        val dev = bondedT310() ?: run {
            _state.update { it.copy(message = "Pair the realme Buds T310 in Android Bluetooth settings first") }
            return@withContext false
        }
        _state.update { it.copy(link = Link.CONNECTING, message = "Connecting…", deviceName = dev.name) }
        val tries = listOf(T310.SPP_UUID to true, T310.SPP_UUID to false, T310.VENDOR_UUID to true)
        for ((uuid, secure) in tries) {
            try {
                val s = if (secure) dev.createRfcommSocketToServiceRecord(UUID.fromString(uuid))
                else dev.createInsecureRfcommSocketToServiceRecord(UUID.fromString(uuid))
                val t0 = System.currentTimeMillis()
                s.connect()
                socket = s
                log.add("Connected on ${uuid.take(8)} (${if (secure) "secure" else "insecure"}) in ${System.currentTimeMillis() - t0} ms")
                startReader(s)
                _state.update { it.copy(link = Link.CONNECTED, message = "Connected", connectedSince = System.currentTimeMillis()) }
                history.event("connected")
                refreshAll(subscribe = true)
                return@withContext true
            } catch (e: IOException) {
                log.add("Connect ${uuid.take(8)} ${if (secure) "secure" else "insecure"} failed: ${e.message}")
            }
        }
        _state.update { it.copy(link = Link.DISCONNECTED, message = "Could not connect. Close realme Link if it is open, and make sure the buds are out of the case.") }
        false
    }

    fun disconnect() {
        runCatching { socket?.close() }
        onLinkLost("Disconnected")
    }

    private fun onLinkLost(why: String) {
        if (socket == null && _state.value.link == Link.DISCONNECTED) return
        socket = null
        pending.values.forEach { it.completeExceptionally(IOException(why)) }
        pending.clear()
        _state.update { it.copy(link = Link.DISCONNECTED, message = why, connectedSince = null) }
        history.event("disconnected")
        log.add(why)
    }

    private fun startReader(s: BluetoothSocket) = Thread({
        val parser = FrameParser()
        val buf = ByteArray(2048)
        try {
            val input = s.inputStream
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                for (p in parser.push(buf, n)) onPacket(p)
            }
        } catch (_: IOException) {
        }
        if (socket === s) onLinkLost("Link closed by the earbuds (case closed or out of range)")
    }, "t310-reader").apply { isDaemon = true; start() }

    private fun onPacket(p: Packet) {
        if (p.isResponse) {
            pending.remove(p.seq)?.let { if (it.isActive) it.complete(p) }
            return
        }
        if (p.cmd == 0x0500) { // time request from the buds: documented answer
            val now = (System.currentTimeMillis() / 1000).toInt()
            write(Frame.build(0x8500, p.seq, byteArrayOf(0, now.toByte(), (now shr 8).toByte(), (now shr 16).toByte(), (now shr 24).toByte())))
            return
        }
        when (val e = BudsEvent.parse(p)) {
            is BudsEvent.Battery -> _state.update { it.copy(battery = Observed(merge(it.battery?.value, e.state))) }.also { history.battery(e.state) }
            is BudsEvent.Wear -> _state.update { it.copy(wear = Observed(e.state)) }
            is BudsEvent.Noise -> _state.update { it.copy(noise = Observed(e.wire)) }
            is BudsEvent.GameMode -> _state.update { s -> s.copy(switches = Observed((s.switches?.value ?: emptyMap()) + (Switch.GAME_MODE.id to e.on))) }
            is BudsEvent.FitResult -> _state.update { it.copy(lastFit = e) }
            is BudsEvent.Raw, null -> log.add("Push 0x%04X %s".format(p.cmd, if (p.payload.firstOrNull()?.toInt() == 6) "(dual list)" else p.payload.toHex()))
        }
    }

    /** A bud missing from a battery report keeps its last level, still with its old timestamp in history. */
    private fun merge(old: BatteryState?, new: BatteryState) =
        BatteryState(new.left ?: old?.left, new.right ?: old?.right, new.case ?: old?.case)

    private fun write(bytes: ByteArray) {
        try { socket?.outputStream?.apply { write(bytes); flush() } } catch (e: IOException) { onLinkLost("Write failed: ${e.message}") }
    }

    /** Sends one typed command and returns the reply payload (status byte first). */
    suspend fun request(c: T310Command, timeoutMs: Long = 2000): ByteArray = ioLock.withLock {
        val s = socket ?: throw IOException("Not connected")
        seq = seq % 0x7F + 1
        val my = seq
        val d = CompletableDeferred<Packet>()
        pending[my] = d
        val t0 = System.nanoTime()
        withContext(Dispatchers.IO) { s.outputStream.write(Frame.build(c.cmd, my, c.payload)); s.outputStream.flush() }
        try {
            val p = withTimeout(timeoutMs) { d.await() }
            if (p.requestCmd != c.cmd) throw IOException("Reply 0x%04X does not match 0x%04X".format(p.cmd, c.cmd))
            log.latency(c.cmd, (System.nanoTime() - t0) / 1_000_000.0)
            p.payload
        } finally {
            pending.remove(my)
        }
    }

    // ---------------- reads ----------------

    suspend fun refreshAll(subscribe: Boolean = false) = guard("Reading device state") {
        val st = _state.value
        val pid = st.productId ?: Decode.productId(request(T310Command.ProductId))
        if (pid != T310.PRODUCT_ID) log.add("Warning: product id $pid is not the T310 (${T310.PRODUCT_ID}); controls are T310-specific")
        val fw = runCatching { Decode.firmware(request(T310Command.Firmware)) }.getOrNull()
        val bat = Decode.battery(request(T310Command.Battery))
        history.battery(bat)
        _state.update {
            it.copy(productId = pid, firmware = fw ?: it.firmware, battery = Observed(merge(it.battery?.value, bat)),
                wear = Observed(Decode.wear(request(T310Command.Wear))),
                noise = Observed(Decode.noise(request(T310Command.GetNoise))),
                eq = Observed(Decode.eq(request(T310Command.GetEq))),
                switches = Observed(Decode.switches(request(T310Command.GetSwitches(Switch.entries)))),
                customEqs = Decode.customEqList(request(T310Command.CustomEqList)),
                dynamicBands = Decode.dynamicBands(request(T310Command.DynamicBands)),
                gestures = if (it.gestures.isEmpty()) Decode.gestures(request(T310Command.Gestures)) else it.gestures,
                holdCycle = runCatching { Decode.holdCycle(request(T310Command.GetHoldCycle)) }.getOrDefault(it.holdCycle),
                codec = runCatching { Decode.codec(request(T310Command.Codec)) }.getOrNull(),
                dual = runCatching { Decode.dualList(request(T310Command.DualList)) }.getOrDefault(it.dual))
        }
        if (subscribe) {
            val offered = request(T310Command.EventCodes)
            val codes = (2 until 2 + (offered[1].toInt() and 0xFF)).map { offered[it].toInt() and 0xFF }.filter { it in 1..6 }
            request(T310Command.Subscribe(codes))
            log.add("Subscribed to events ${codes.joinToString { "%02X".format(it) }}")
        }
    }

    suspend fun refreshBattery() = guard("Battery") {
        val b = Decode.battery(request(T310Command.Battery))
        history.battery(b)
        _state.update { it.copy(battery = Observed(merge(it.battery?.value, b))) }
    }

    /** Re-reads in-ear state (cheap, single request). */
    suspend fun refreshWear() {
        if (_state.value.link != Link.CONNECTED || _state.value.busy) return
        runCatching { Decode.wear(request(T310Command.Wear)) }.onSuccess { w -> _state.update { it.copy(wear = Observed(w)) } }
    }

    // ---------------- verified writes ----------------

    suspend fun setNoise(mode: NoiseMode): Boolean = guard("Noise control") {
        ok(request(T310Command.SetNoise(mode)), 0x0404)
        delay(300)
        val got = Decode.noise(request(T310Command.GetNoise))
        _state.update { it.copy(noise = Observed(got)) }
        if (got != mode.wire) throw IOException("Earbuds report ${NoiseMode.of(got)?.label ?: "0x%02X".format(got)} instead of ${mode.label}")
    }

    suspend fun selectEq(id: Int): Boolean = guard("EQ") {
        ok(request(T310Command.SelectEq(id)), 0x0406)
        delay(300)
        val got = Decode.eq(request(T310Command.GetEq))
        _state.update { it.copy(eq = Observed(got)) }
        if (got != id) throw IOException("Earbuds report EQ $got instead of $id")
    }

    suspend fun setSwitch(sw: Switch, on: Boolean): Boolean = guard(sw.label) {
        ok(request(T310Command.SetSwitch(sw, on)), 0x0403)
        delay(if (sw == Switch.GAME_MODE) 1200 else 400)   // game mode applies about 1 s after the ack
        val all = Decode.switches(request(T310Command.GetSwitches(Switch.entries)))
        _state.update { it.copy(switches = Observed(all)) }
        if (all[sw.id] != on) throw IOException("${sw.label} reads back ${all[sw.id]}")
    }

    /** Dynamic sound band (1 low, 2 mid, 3 high), −5..+5, written then read back. */
    suspend fun setDynamicBand(band: Int, level: Int): Boolean = guard("Dynamic sound") {
        ok(request(T310Command.SetDynamicBand(band, level.coerceIn(-5, 5))), 0x041B)
        delay(300)
        val got = Decode.dynamicBands(request(T310Command.DynamicBands))
        _state.update { it.copy(dynamicBands = got) }
        if (got[band] != level.coerceIn(-5, 5)) throw IOException("Band $band reads back ${got[band]}")
    }

    suspend fun createCustomEq(name: String, gains: IntArray): Boolean = guard("Custom EQ") {
        if (_state.value.customEqs.size >= T310.MAX_CUSTOM_EQ) throw IOException("All ${T310.MAX_CUSTOM_EQ} custom slots are used")
        ok(request(T310Command.CreateCustomEq(name, gains)), 0x0418)
        delay(300)
        val list = Decode.customEqList(request(T310Command.CustomEqList))
        _state.update { it.copy(customEqs = list, eq = Observed(Decode.eq(request(T310Command.GetEq)))) }
        if (list.none { it.name == name }) throw IOException("Profile not in the list after creation")
    }

    suspend fun deleteCustomEq(p: CustomEq): Boolean = guard("Delete custom EQ") {
        ok(request(T310Command.DeleteCustomEq(p.id, p.name)), 0x0418)
        delay(300)
        val list = Decode.customEqList(request(T310Command.CustomEqList))
        val eq = Decode.eq(request(T310Command.GetEq))
        _state.update { it.copy(customEqs = list, eq = Observed(eq)) }
        if (list.any { it.id == p.id && it.name == p.name }) throw IOException("Profile still listed")
    }

    /** Applies a profile: only verified commands, each read back. */
    suspend fun applyProfile(p: AncProfile): Boolean {
        var ok = setNoise(p.noise)
        p.eq?.let { ok = selectEq(it.id) && ok }
        return ok
    }

    suspend fun setHoldCycle(c: HoldCycle): Boolean = guard("Hold gesture") {
        ok(request(T310Command.SetHoldCycle(c)), 0x0404)
        delay(300)
        val got = Decode.holdCycle(request(T310Command.GetHoldCycle))
        _state.update { it.copy(holdCycle = got) }
        if (got != c.mask) throw IOException("Hold cycle reads back 0x%02X".format(got))
    }

    /** Changes one gesture's function: read the table, change one entry, write it all, read back. */
    suspend fun setGesture(side: Int, act: Int, fn: Int): Boolean = guard("Touch control") {
        val table = Decode.gestures(request(T310Command.Gestures))
        if (table.none { it.side == side && it.act == act }) throw IOException("No such gesture on this unit")
        val next = table.map { if (it.side == side && it.act == act) it.copy(fn = fn) else it }
        ok(request(T310Command.SetGestures(next)), 0x0401)
        delay(300)
        val back = Decode.gestures(request(T310Command.Gestures))
        _state.update { it.copy(gestures = back) }
        if (back.firstOrNull { it.side == side && it.act == act }?.fn != fn) throw IOException("Gesture reads back unchanged")
    }

    /** Find-my-buds tone. Loud: only with the buds out of the ears. */
    suspend fun ringBuds(on: Boolean): Boolean = guard(if (on) "Ringing buds" else "Stop ringing") {
        ok(request(T310Command.FindBuds(on)), 0x0400)
        _state.update { it.copy(ringing = on) }
    }

    /** Starts the fit test; the result arrives as a push (event 04) and lands in state.lastFit. */
    suspend fun startFitTest(): Boolean = guard("Fit test") {
        _state.update { it.copy(lastFit = null) }
        ok(request(T310Command.FitTest(true)), 0x0405)
    }

    /** A vibe = noise mode + earbud EQ + effect switches, each written only if different, each read back. */
    @Volatile private var sceneBefore: Snapshot? = null

    /** Tapping the scene that is already on turns it off: the buds go back to what they were before any scene (or Chill if unknown). */
    suspend fun endVibe(): Boolean {
        val back = sceneBefore
        sceneBefore = null
        val ok = if (back != null) restore(back) else applyVibe(Vibe.CHILL, remember = false)
        if (ok) _state.update { it.copy(message = "Scene off") }
        return ok
    }

    suspend fun applyVibe(v: Vibe, remember: Boolean = true): Boolean {
        // remember what the buds were doing before the first scene, so switching scene to scene still ends where you started
        if (remember && Vibe.entries.none { it.matches(_state.value) }) sceneBefore = snapshot()
        var ok = true
        if (_state.value.noise?.value != v.noise.wire) ok = setNoise(v.noise)
        if (ok && _state.value.eq?.value != v.eq.id) ok = selectEq(v.eq.id)
        for (sw in Vibe.MANAGED) {
            if (!ok) break
            val want = sw in v.on
            if (_state.value.switches?.value?.get(sw.id) != want) ok = setSwitch(sw, want)
        }
        if (ok) _state.update { it.copy(message = "${v.label} is on") }
        return ok
    }

    /** What the buds are set to right now (noise, EQ, effect switches), so an automation can put it back. */
    data class Snapshot(val noise: Int?, val eq: Int?, val switches: Map<Int, Boolean>)

    fun snapshot() = _state.value.let { s -> Snapshot(s.noise?.value, s.eq?.value, s.switches?.value?.filterKeys { k -> Vibe.MANAGED.any { it.id == k } } ?: emptyMap()) }

    /** Restores a snapshot, writing only what differs, each write read back. */
    suspend fun restore(snap: Snapshot): Boolean {
        var ok = true
        snap.noise?.let { w -> NoiseMode.of(w)?.let { m -> if (_state.value.noise?.value != w) ok = setNoise(m) } }
        snap.eq?.let { e -> if (ok && _state.value.eq?.value != e) ok = selectEq(e) }
        for ((id, on) in snap.switches) {
            if (!ok) break
            val sw = Switch.of(id) ?: continue
            if (_state.value.switches?.value?.get(id) != on) ok = setSwitch(sw, on)
        }
        return ok
    }

    /** Installs (or replaces) one of Sammy's own custom EQ profiles, selects it, and verifies the gains read back. */
    suspend fun installOwnEq(name: String, gains: IntArray): Boolean = guard("Install $name") {
        var list = Decode.customEqList(request(T310Command.CustomEqList))
        list.firstOrNull { it.name == name }?.let { old ->      // only ever replaces a profile with this exact Sammy name
            ok(request(T310Command.DeleteCustomEq(old.id, old.name)), 0x0418); delay(300)
            list = Decode.customEqList(request(T310Command.CustomEqList))
        }
        if (list.size >= T310.MAX_CUSTOM_EQ) throw IOException("All ${T310.MAX_CUSTOM_EQ} custom slots are used. Delete one in Sound first.")
        ok(request(T310Command.CreateCustomEq(name, gains)), 0x0418)
        delay(400)
        list = Decode.customEqList(request(T310Command.CustomEqList))
        val mine = list.firstOrNull { it.name == name } ?: throw IOException("Profile not listed after install")
        if (Decode.eq(request(T310Command.GetEq)) != mine.id) { ok(request(T310Command.SelectEq(mine.id)), 0x0406); delay(300) }
        val eq = Decode.eq(request(T310Command.GetEq))
        _state.update { it.copy(customEqs = list, eq = Observed(eq)) }
        val back = mine.bands.map { it.second }
        if (back.size == 6 && back != gains.toList()) throw IOException("Gains read back as $back")
        if (eq != mine.id) throw IOException("Profile installed but not selected")
    }

    private fun ok(p: ByteArray, cmd: Int) { if (p.isEmpty() || p[0].toInt() != 0) throw DeviceRefused(cmd, p.firstOrNull()?.toInt()?.and(0xFF) ?: -1) }

    private suspend fun guard(what: String, block: suspend () -> Unit): Boolean {
        if (socket == null && !connectNow()) return false
        queued.incrementAndGet(); _state.update { it.copy(busy = true) }
        return writeLock.withLock {
            try {
                block(); _state.update { it.copy(message = "$what: done", busy = queued.get() > 1) }; true
            } catch (e: Exception) {
                log.add("$what failed: ${e.message}")
                _state.update { it.copy(message = "$what failed: ${e.message}", busy = queued.get() > 1) }
                false
            } finally { queued.decrementAndGet() }
        }
    }
}

/** One-tap sound scenes built only from commands verified on this T310. */
enum class Vibe(val label: String, val tagline: String, val noise: NoiseMode, val eq: EqPreset, val on: Set<Switch>) {
    DAILY("Daily", "Your everyday sound", NoiseMode.ANC, EqPreset.CLEAR_BASS, setOf(Switch.DYNAMIC_BASS, Switch.WIND_REDUCTION)),
    BEAST("Beast", "Full isolation, maximum low end", NoiseMode.ANC, EqPreset.BASS_BOOST, setOf(Switch.DYNAMIC_BASS, Switch.SPATIAL_3D)),
    CINEMA("Cinema", "Wide, deep, immersive", NoiseMode.ANC, EqPreset.CLEAR_BASS, setOf(Switch.SPATIAL_3D)),
    GAMER("Gamer", "Low latency, footsteps forward", NoiseMode.ANC, EqPreset.CLEAR_BASS, setOf(Switch.GAME_MODE)),
    FOCUS("Focus", "Silence and a neutral sound", NoiseMode.ANC, EqPreset.NATURE_BALANCE, emptySet()),
    AWARE("Aware", "Hear the world, wind shield on", NoiseMode.TRANSPARENCY, EqPreset.CLEAR_VOCALS, setOf(Switch.WIND_REDUCTION)),
    CALLS("Calls", "Your voice, crisp and clear", NoiseMode.TRANSPARENCY, EqPreset.CLEAR_VOCALS, setOf(Switch.VOICE_ENHANCE, Switch.WIND_REDUCTION)),
    CHILL("Chill", "Everything off, pure and easy", NoiseMode.OFF, EqPreset.NATURE_BALANCE, emptySet());

    val summary get() = (listOf(if (noise == NoiseMode.ANC) "ANC" else noise.label, eq.label) + on.map { SHORT[it] ?: it.label }).joinToString(" · ")

    fun matches(s: BudsState): Boolean = s.noise?.value == noise.wire && s.eq?.value == eq.id &&
        MANAGED.all { s.switches?.value?.get(it.id) == (it in on) }

    companion object {
        val MANAGED = listOf(Switch.DYNAMIC_BASS, Switch.SPATIAL_3D, Switch.GAME_MODE, Switch.WIND_REDUCTION, Switch.VOICE_ENHANCE)
        val SHORT = mapOf(Switch.DYNAMIC_BASS to "Dyn bass", Switch.SPATIAL_3D to "3D", Switch.GAME_MODE to "Game",
            Switch.WIND_REDUCTION to "Wind", Switch.VOICE_ENHANCE to "Voice")
    }
}

/** Tuned 6-band curves (50/250/1k/4k/8k/16k Hz, −6..+6 dB) installed into the earbuds' custom EQ slots. */
enum class SoundPack(val label: String, val blurb: String, val gains: IntArray) {
    PUNCH("Sammy Punch", "Hard-hitting kick, sparkling top", intArrayOf(6, 3, -1, 1, 3, 2)),
    SUB("Sub Rumble", "Deep sub-bass for hip-hop and EDM", intArrayOf(6, 4, -2, 0, 1, 0)),
    CINEMA("Cinema", "Big lows, clear dialogue", intArrayOf(5, 2, 0, 3, 3, 2)),
    VOCAL("Vocal Pop", "Vocals right up front", intArrayOf(-2, 0, 3, 4, 2, 1)),
    CRYSTAL("Crystal", "Detail and air for acoustic and lo-fi", intArrayOf(-1, 0, 1, 4, 5, 4)),
}

/** Software profiles that map to verified T310 commands only. */
enum class AncProfile(val label: String, val noise: NoiseMode, val eq: EqPreset? = null, val note: String) {
    TRAVEL_MAX("Travel max", NoiseMode.ANC, note = "Strongest ANC the T310 has, for seated travel"),
    TRAIN("Train", NoiseMode.ANC, EqPreset.BASS_BOOST, note = "ANC with a fuller low end"),
    STUDY("Study", NoiseMode.ANC, EqPreset.NATURE_BALANCE, note = "ANC with a neutral sound"),
    OFFICE("Office", NoiseMode.TRANSPARENCY, note = "Hear colleagues; switch to ANC for focus"),
    AMBIENT("Ambient", NoiseMode.TRANSPARENCY, note = "Transparency"),
    CALL("Call", NoiseMode.TRANSPARENCY, EqPreset.CLEAR_VOCALS, note = "Hear your own voice; clearer voices"),
    RIDE_SAFETY("Ride safety", NoiseMode.TRANSPARENCY, note = "ANC is locked out. Earbuds are no substitute for road awareness: use one bud or none while riding"),
}
