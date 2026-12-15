package ai.sammybuds.app

import ai.sammybuds.dsp.Band
import ai.sammybuds.dsp.DspChain
import ai.sammybuds.dsp.DspSettings
import ai.sammybuds.dsp.FilterType
import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sound Lab player: a test signal processed by [DspChain] in real time and played through AudioTrack.
 * This processes only Sammy's own playback; other apps' audio is untouched.
 */
class SoundLabPlayer {
    enum class Signal(val label: String) { PINK("Pink noise"), SWEEP("Slow sweep 40 Hz–16 kHz"), MUSIC_LIKE("Bass + vocal tones") }

    private val fs = 48000
    private val chain = DspChain(fs.toDouble())
    @Volatile private var running = false
    @Volatile var peakDbfs = -120.0; private set
    val clipped get() = chain.clippedSamples

    fun apply(s: DspSettings) = synchronized(chain) { chain.apply(s) }
    fun responseDb(f: Double) = synchronized(chain) { chain.responseDb(f) }

    fun start(signal: Signal) {
        if (running) return
        running = true
        Thread({
            val minBuf = AudioTrack.getMinBufferSize(fs, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(minBuf * 2).build()
            track.play()
            val frames = 1024
            val buf = FloatArray(frames * 2)
            var n = 0L
            val b = DoubleArray(7)
            val rnd = Random(1)
            while (running) {
                for (i in 0 until frames) {
                    val t = (n + i).toDouble() / fs
                    val x = when (signal) {
                        Signal.PINK -> { // Paul Kellet's pink filter
                            val w = rnd.nextDouble(-1.0, 1.0)
                            b[0] = 0.99886 * b[0] + w * 0.0555179; b[1] = 0.99332 * b[1] + w * 0.0750759
                            b[2] = 0.96900 * b[2] + w * 0.1538520; b[3] = 0.86650 * b[3] + w * 0.3104856
                            b[4] = 0.55000 * b[4] + w * 0.5329522; b[5] = -0.7616 * b[5] - w * 0.0168980
                            val p = (b[0] + b[1] + b[2] + b[3] + b[4] + b[5] + b[6] + w * 0.5362) * 0.05
                            b[6] = w * 0.115926; p
                        }
                        Signal.SWEEP -> { // exponential sweep, 40 Hz x 400 = 16 kHz over 20 s, repeating
                            val period = 20.0
                            0.2 * sin(2 * PI * 40.0 * period / Math.log(400.0) * (Math.pow(400.0, (t % period) / period) - 1))
                        }
                        Signal.MUSIC_LIKE -> 0.12 * sin(2 * PI * 60 * t) + 0.08 * sin(2 * PI * 220 * t) + 0.06 * sin(2 * PI * 1200 * t) * (0.5 + 0.5 * sin(2 * PI * 3 * t)) + 0.03 * sin(2 * PI * 6000 * t)
                    }
                    buf[2 * i] = x.toFloat(); buf[2 * i + 1] = x.toFloat()
                }
                n += frames
                synchronized(chain) { chain.process(buf, frames) }
                peakDbfs = 20 * log10(maxOf(buf.maxOf { abs(it) }.toDouble(), 1e-6))
                track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
            }
            track.stop(); track.release()
        }, "sound-lab").start()
    }

    fun stop() { running = false }
}

/**
 * Focus & sleep sounds generated live on the phone (realme Link's "white noise" page is phone-side too).
 * Endless, no downloads, with a gentle fade and an optional sleep timer.
 */
class FocusSounds {
    enum class Kind(val label: String) { WHITE("White"), PINK("Pink"), BROWN("Brown"), RAIN("Rain"), OCEAN("Ocean"), FAN("Fan") }

    private val fs = 44100
    @Volatile private var running = false
    @Volatile var volume = 0.5f
    @Volatile var kind = Kind.BROWN
    @Volatile private var stopAt = 0L

    val playing get() = running

    fun start(minutes: Int) {
        stopAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L
        if (running) return
        running = true
        Thread({
            val min = AudioTrack.getMinBufferSize(fs, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(min * 4).build()
            track.play()
            val n = 2048; val buf = FloatArray(n * 2)
            val rnd = Random(System.nanoTime())
            val pk = Array(2) { DoubleArray(7) }; val br = DoubleArray(2); val lp = DoubleArray(2); var t = 0L
            var gain = 0.0
            while (running) {
                val fadingOut = stopAt in 1..System.currentTimeMillis()
                for (i in 0 until n) {
                    gain = if (fadingOut) gain * 0.99997 else minOf(1.0, gain + 1.0 / (fs * 2))
                    val sec = (t + i).toDouble() / fs
                    for (ch in 0..1) {
                        val w = rnd.nextDouble(-1.0, 1.0)
                        val b = pk[ch]
                        b[0] = 0.99886 * b[0] + w * 0.0555179; b[1] = 0.99332 * b[1] + w * 0.0750759; b[2] = 0.96900 * b[2] + w * 0.1538520
                        b[3] = 0.86650 * b[3] + w * 0.3104856; b[4] = 0.55000 * b[4] + w * 0.5329522; b[5] = -0.7616 * b[5] - w * 0.0168980
                        val pink = (b[0] + b[1] + b[2] + b[3] + b[4] + b[5] + b[6] + w * 0.5362) * 0.11; b[6] = w * 0.115926
                        br[ch] = (br[ch] + 0.02 * w) / 1.02
                        val brown = br[ch] * 3.5
                        val x = when (kind) {
                            Kind.WHITE -> w * 0.25
                            Kind.PINK -> pink
                            Kind.BROWN -> brown
                            Kind.RAIN -> pink * 0.7 + (if (rnd.nextDouble() < 0.0009) rnd.nextDouble(-0.6, 0.6) else 0.0)
                            Kind.OCEAN -> brown * (0.35 + 0.65 * (0.5 + 0.5 * sin(2 * PI * sec / (9.0 + ch))).pow(2))
                            Kind.FAN -> { lp[ch] = lp[ch] * 0.92 + pink * 0.08; lp[ch] * 3.0 + 0.02 * sin(2 * PI * 118 * sec) }
                        }
                        buf[2 * i + ch] = (x * gain * volume).toFloat().coerceIn(-1f, 1f)
                    }
                }
                t += n
                track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
                if (fadingOut && gain < 0.001) running = false
            }
            track.stop(); track.release()
        }, "focus-sounds").start()
    }

    fun stop() { running = false }
}

private fun Double.pow(p: Int) = Math.pow(this, p.toDouble())

/**
 * Sound ID: a generated full-range groove (kick, bass, snare, hats, chords, bell lead, air) played through
 * the same six bands the earbuds' custom EQ has (50/250/1k/4k/8k/16k Hz), so what you hear while tuning
 * is what gets installed into the buds.
 */
class GroovePlayer {
    private val fs = 44100
    private val chain = DspChain(fs.toDouble())
    @Volatile private var running = false
    val playing get() = running

    private var gains = IntArray(6)
    private var studio = DspSettings()

    /** Phone-only extras for auditioning: compressor, crossfeed, stereo width, preamp. */
    fun setStudio(compressor: Boolean, crossfeed: Double, width: Double, preampDb: Double) {
        studio = DspSettings(preampDb = preampDb, compressor = compressor, crossfeed = crossfeed, stereoWidth = width); setGains(gains)
    }

    fun setGains(g: IntArray) = synchronized(chain) {
        gains = g.copyOf()
        val f = ai.sammybuds.protocol.T310.EQ_FREQS_HZ
        chain.apply(studio.copy(preampDb = studio.preampDb - maxOf(0, g.maxOrNull() ?: 0).toDouble(), bands = List(6) { i ->
            Band(f[i].toDouble().coerceAtMost(fs * 0.45), g[i].toDouble(), 0.9,
                when (i) { 0 -> FilterType.LOW_SHELF; 5 -> FilterType.HIGH_SHELF; else -> FilterType.PEAK })
        }))
    }

    fun start() {
        if (running) return
        running = true
        Thread({
            val min = AudioTrack.getMinBufferSize(fs, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(min * 4).build()
            track.play()
            val beat = 60.0 / 100; val bar = beat * 4
            val bassNotes = doubleArrayOf(55.0, 55.0, 43.65, 49.0)
            val chords = arrayOf(doubleArrayOf(220.0, 261.6, 329.6), doubleArrayOf(174.6, 220.0, 261.6), doubleArrayOf(261.6, 329.6, 392.0), doubleArrayOf(196.0, 246.9, 293.7))
            val melody = doubleArrayOf(880.0, 1046.5, 1318.5, 1174.7, 1046.5, 880.0, 987.8, 784.0)
            val rnd = Random(3); var hp = 0.0; var prevN = 0.0; var air = 0.0
            val n = 1024; val buf = FloatArray(n * 2); var k = 0L
            while (running) {
                for (i in 0 until n) {
                    val t = (k + i).toDouble() / fs
                    val loopT = t % (bar * 4); val barIdx = (loopT / bar).toInt(); val inBeat = t % beat; val beatIdx = ((t % bar) / beat).toInt()
                    var x = 0.0
                    // kick on 1 and 3, plus the "and" of 3
                    val tb = t % bar
                    val kt2 = doubleArrayOf(0.0, 2 * beat, 2.5 * beat).filter { tb >= it }.minOf { tb - it }
                    if (kt2 < 0.5) x += 0.55 * sin(2 * PI * (48 * kt2 + 70 / 28.0 * (1 - Math.exp(-28 * kt2)))) * Math.exp(-7 * kt2)
                    val w = rnd.nextDouble(-1.0, 1.0)
                    // snare on 2 and 4
                    if (beatIdx == 1 || beatIdx == 3) x += (0.28 * w * Math.exp(-16 * inBeat) + 0.18 * sin(2 * PI * 185 * inBeat) * Math.exp(-22 * inBeat))
                    // hats on 8ths (high-passed noise)
                    hp = w - prevN; prevN = w
                    val ht = t % (beat / 2)
                    x += 0.10 * hp * Math.exp(-70 * ht)
                    // bass: three harmonics, gated per 8th
                    val bf = bassNotes[barIdx]; val gate = Math.exp(-3 * ((t % (beat / 2))))
                    x += gate * (0.20 * sin(2 * PI * bf * t) + 0.09 * sin(2 * PI * 2 * bf * t) + 0.05 * sin(2 * PI * 3 * bf * t))
                    // chords pad
                    chords[barIdx].forEach { f -> x += 0.035 * (sin(2 * PI * f * t) + sin(2 * PI * f * 1.003 * t)) }
                    // bell lead, one note per beat
                    val mf = melody[(barIdx * 4 + beatIdx) % melody.size]
                    x += Math.exp(-5 * inBeat) * (0.07 * sin(2 * PI * mf * t) + 0.03 * sin(2 * PI * 2 * mf * t) + 0.015 * sin(2 * PI * 4 * mf * t))
                    // air: faint shimmer
                    air = 0.6 * air + 0.4 * hp
                    x += 0.012 * hp
                    val l = x * 0.8; val r = x * 0.8 + 0.01 * air
                    buf[2 * i] = l.toFloat(); buf[2 * i + 1] = r.toFloat()
                }
                k += n
                synchronized(chain) { chain.process(buf, n) }
                track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
            }
            track.stop(); track.release()
        }, "sound-id").start()
    }

    fun stop() { running = false }
}

/** Result of one Mic Lab take. */
data class Take(val label: String, val pcm: ShortArray, val rmsDb: Double, val peakDb: Double, val noiseFloorDb: Double,
                val clippedPct: Double, val effects: String) {
    val snrEstimateDb get() = rmsDb - noiseFloorDb
}

/**
 * Microphone Lab: records the selected input (the earbuds' mic when they are the active
 * call-audio route, otherwise the phone mic). Raw = MIC source with no effects. Processed =
 * VOICE_COMMUNICATION source with the platform's NoiseSuppressor / AEC / AGC where the phone has them.
 * One suppressor only: the platform's; Sammy does not stack a second one on top.
 */
class MicLab {
    private val fs = 16000

    fun available() = "Noise suppressor: ${NoiseSuppressor.isAvailable()}, echo canceller: ${AcousticEchoCanceler.isAvailable()}, gain control: ${AutomaticGainControl.isAvailable()}"

    /** The buds' microphone as an input, if the phone exposes it (Bluetooth SCO, the call-audio link). */
    fun budsMic(ctx: android.content.Context): android.media.AudioDeviceInfo? =
        ctx.getSystemService(android.media.AudioManager::class.java).getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET }

    /**
     * Records [seconds]. With [buds] the call-audio link to the earbuds is opened first (music pauses while it is open),
     * so the take comes from the T310's own microphone. Returns the take and which input was really used.
     */
    @SuppressLint("MissingPermission")
    fun record(ctx: android.content.Context, seconds: Int, processed: Boolean, buds: Boolean, scene: String): Take {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        var routed = "Phone mic"
        val budsDev = if (buds) budsMic(ctx) else null
        val oldMode = am.mode
        if (buds && budsDev != null && android.os.Build.VERSION.SDK_INT >= 31) {
            am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
            val out = am.availableCommunicationDevices.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET }
            if (out != null && am.setCommunicationDevice(out)) { Thread.sleep(1200); routed = "Buds mic (${budsDev.productName})" }
        }
        try {
            val t = recordInner(seconds, processed, if (routed.startsWith("Buds")) budsDev else null)
            return t.copy(label = "${if (processed) "Processed" else "Raw"} · $scene · $routed")
        } finally {
            if (routed.startsWith("Buds") && android.os.Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            am.mode = oldMode
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordInner(seconds: Int, processed: Boolean, device: android.media.AudioDeviceInfo?): Take {
        val src = if (processed || device != null) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
        val min = AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(src, fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
        device?.let { rec.preferredDevice = it }
        val fx = mutableListOf<String>()
        if (!processed && device != null) fx += "buds' own call DSP (can't be bypassed over Bluetooth)"
        val effects = if (processed) listOfNotNull(
            NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true; fx += "NS" },
            AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true; fx += "AEC" },
            AutomaticGainControl.create(rec.audioSessionId)?.also { it.enabled = true; fx += "AGC" },
        ) else emptyList()
        val out = ShortArray(fs * seconds)
        rec.startRecording()
        var off = 0
        while (off < out.size) { val n = rec.read(out, off, minOf(1024, out.size - off)); if (n <= 0) break; off += n }
        rec.stop(); rec.release(); effects.forEach { it.release() }
        return analyse(if (processed) "Processed" else "Raw", out, if (fx.isEmpty()) "none" else fx.joinToString("+"))
    }

    fun analyse(label: String, pcm: ShortArray, fx: String): Take {
        val win = fs / 50 // 20 ms windows
        val levels = (0 until pcm.size / win).map { w ->
            var s = 0.0; for (i in w * win until (w + 1) * win) { val v = pcm[i] / 32768.0; s += v * v }
            10 * log10(maxOf(s / win, 1e-12))
        }.sorted()
        val skip = minOf(fs / 4, pcm.size) // ignore the start-up transient
        var s = 0.0; var peak = 0; var clip = 0
        for (i in skip until pcm.size) { val v = pcm[i].toInt(); s += (v / 32768.0) * (v / 32768.0); peak = maxOf(peak, abs(v)); if (abs(v) >= 32700) clip++ }
        val rms = 10 * log10(maxOf(s / maxOf(1, pcm.size - skip), 1e-12))
        val floor = if (levels.isEmpty()) -120.0 else levels[levels.size / 10]  // 10th percentile window = noise floor estimate
        return Take(label, pcm, rms, 20 * log10(maxOf(peak, 1) / 32768.0), floor, 100.0 * clip / maxOf(1, pcm.size - skip), fx)
    }

    fun play(t: Take) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(t.pcm.size * 2).build()
        track.write(t.pcm, 0, t.pcm.size)
        track.play()
        Thread { Thread.sleep(t.pcm.size * 1000L / fs + 300); track.release() }.start()
    }

    /** Writes a 16 kHz mono WAV to [dir] so takes can be compared outside the app. */
    fun exportWav(t: Take, dir: java.io.File): java.io.File {
        val f = java.io.File(dir, "mic-${t.label.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)}-${System.currentTimeMillis()}.wav")
        val data = java.nio.ByteBuffer.allocate(44 + t.pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + t.pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(fs).putInt(fs * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(t.pcm.size * 2)
        t.pcm.forEach { data.putShort(it) }
        f.writeBytes(data.array())
        return f
    }
}
