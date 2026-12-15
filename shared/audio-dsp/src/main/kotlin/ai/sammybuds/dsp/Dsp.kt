package ai.sammybuds.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Software DSP for audio that Sammy Buds itself plays (Sound Lab, Microphone Lab A/B playback).
 * It does not and cannot change other apps' audio; device EQ (on the earbuds) is separate.
 */
enum class FilterType { PEAK, LOW_SHELF, HIGH_SHELF }

data class Band(val freqHz: Double, val gainDb: Double, val q: Double = 1.0, val type: FilterType = FilterType.PEAK)

/** RBJ cookbook biquad, transposed direct form II, one instance per channel. */
class Biquad(band: Band, private val fs: Double) {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var z1 = 0.0; private var z2 = 0.0

    init { set(band) }

    fun set(band: Band) {
        val a = 10.0.pow(band.gainDb / 40.0)
        val w0 = 2 * PI * band.freqHz / fs
        val cw = cos(w0); val alpha = sin(w0) / (2 * band.q)
        val (nb0, nb1, nb2, na0, na1, na2) = when (band.type) {
            FilterType.PEAK -> Six(1 + alpha * a, -2 * cw, 1 - alpha * a, 1 + alpha / a, -2 * cw, 1 - alpha / a)
            FilterType.LOW_SHELF -> {
                val s = 2 * sqrt(a) * alpha
                Six(a * ((a + 1) - (a - 1) * cw + s), 2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) - (a - 1) * cw - s),
                    (a + 1) + (a - 1) * cw + s, -2 * ((a - 1) + (a + 1) * cw), (a + 1) + (a - 1) * cw - s)
            }
            FilterType.HIGH_SHELF -> {
                val s = 2 * sqrt(a) * alpha
                Six(a * ((a + 1) + (a - 1) * cw + s), -2 * a * ((a - 1) + (a + 1) * cw), a * ((a + 1) + (a - 1) * cw - s),
                    (a + 1) - (a - 1) * cw + s, 2 * ((a - 1) - (a + 1) * cw), (a + 1) - (a - 1) * cw - s)
            }
        }
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
    }

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    /** Exact magnitude response in dB from the coefficients. */
    fun responseDb(f: Double): Double {
        val w = 2 * PI * f / fs
        val (c1, s1, c2, s2) = listOf(cos(w), sin(w), cos(2 * w), sin(2 * w))
        val nr = b0 + b1 * c1 + b2 * c2; val ni = -(b1 * s1 + b2 * s2)
        val dr = 1 + a1 * c1 + a2 * c2; val di = -(a1 * s1 + a2 * s2)
        return 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di))
    }

    private data class Six(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double)
}

/** Feed-forward compressor/limiter with peak detection. threshold <= 0 dBFS. */
class Dynamics(var thresholdDb: Double, var ratio: Double, attackMs: Double, releaseMs: Double, fs: Double) {
    private val att = if (attackMs <= 0) 0.0 else exp(-1.0 / (attackMs * 0.001 * fs))   // 0 = instant (limiter)
    private val rel = exp(-1.0 / (releaseMs * 0.001 * fs))
    private var env = 0.0
    fun gainFor(x: Double): Double {
        val lvl = abs(x)
        env = if (lvl > env) att * env + (1 - att) * lvl else rel * env + (1 - rel) * lvl
        val db = 20 * log10(max(env, 1e-9))
        if (db <= thresholdDb) return 1.0
        val outDb = thresholdDb + (db - thresholdDb) / ratio
        return 10.0.pow((outDb - db) / 20)
    }
}

data class DspSettings(
    val preampDb: Double = 0.0,
    val bands: List<Band> = emptyList(),
    val balance: Double = 0.0,            // -1 left .. +1 right
    val crossfeed: Double = 0.0,          // 0..0.5
    val stereoWidth: Double = 1.0,        // 0 mono .. 2 wide
    val compressor: Boolean = false,
    val limiterCeilingDb: Double = -1.0,
)

/** Complete stereo chain: preamp -> EQ -> width -> crossfeed -> balance -> compressor -> limiter. */
class DspChain(val fs: Double, settings: DspSettings = DspSettings()) {
    var settings = settings; private set
    private var left = emptyList<Biquad>(); private var right = emptyList<Biquad>()
    private val comp = Dynamics(-18.0, 3.0, 10.0, 150.0, fs)
    private val lim = Dynamics(-1.0, 50.0, 0.0, 60.0, fs)
    var clippedSamples = 0L; private set

    init { apply(settings) }

    fun apply(s: DspSettings) {
        settings = s
        left = s.bands.map { Biquad(it, fs) }
        right = s.bands.map { Biquad(it, fs) }
        lim.thresholdDb = s.limiterCeilingDb
    }

    fun responseDb(f: Double): Double = settings.preampDb + left.sumOf { it.responseDb(f) }

    /** In place, interleaved stereo floats in -1..1. */
    fun process(buf: FloatArray, frames: Int) {
        val s = settings
        val pre = 10.0.pow(s.preampDb / 20)
        val gl = if (s.balance > 0) 1 - s.balance else 1.0
        val gr = if (s.balance < 0) 1 + s.balance else 1.0
        for (i in 0 until frames) {
            var l = buf[2 * i] * pre; var r = buf[2 * i + 1] * pre
            for (f in left) l = f.process(l)
            for (f in right) r = f.process(r)
            val m = (l + r) / 2; val d = (l - r) / 2 * s.stereoWidth
            l = m + d; r = m - d
            if (s.crossfeed > 0) { val nl = l + s.crossfeed * r; val nr = r + s.crossfeed * l; l = nl / (1 + s.crossfeed); r = nr / (1 + s.crossfeed) }
            l *= gl; r *= gr
            if (s.compressor) { val g = comp.gainFor(max(abs(l), abs(r))); l *= g; r *= g }
            val g = lim.gainFor(max(abs(l), abs(r))); l *= g; r *= g
            if (abs(l) > 1 || abs(r) > 1) clippedSamples++
            buf[2 * i] = l.coerceIn(-1.0, 1.0).toFloat(); buf[2 * i + 1] = r.coerceIn(-1.0, 1.0).toFloat()
        }
    }
}

object Presets {
    val TEN_BAND_HZ = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
    val TWENTY_BAND_HZ = DoubleArray(20) { 25.0 * 2.0.pow(it / 2.0) }.map { it.coerceAtMost(20000.0) }.toDoubleArray()

    fun tenBand(vararg gains: Double): List<Band> = TEN_BAND_HZ.mapIndexed { i, f -> Band(f, gains[i], 1.41) }

    /** Software presets. The preamp is set so the largest boost does not raise peak level. */
    val all: Map<String, List<Band>> = linkedMapOf(
        "Balanced" to tenBand(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        "Bass" to tenBand(5.0, 4.0, 3.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        "Deep Bass" to tenBand(7.0, 6.0, 4.0, 1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        "Vocal" to tenBand(-2.0, -1.0, 0.0, 1.0, 2.0, 3.0, 3.0, 1.0, 0.0, -1.0),
        "Clear Speech" to tenBand(-6.0, -4.0, -2.0, 0.0, 2.0, 3.0, 4.0, 3.0, 1.0, 0.0),
        "EDM" to tenBand(5.0, 4.0, 1.0, 0.0, -1.0, 0.0, 1.0, 2.0, 3.0, 3.0),
        "Hip-Hop" to tenBand(5.0, 4.0, 2.0, 1.0, -1.0, -1.0, 1.0, 1.0, 2.0, 2.0),
        "Classical" to tenBand(3.0, 2.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 3.0),
        "Acoustic" to tenBand(2.0, 2.0, 1.0, 1.0, 0.0, 1.0, 2.0, 2.0, 1.0, 1.0),
        "Gaming" to tenBand(2.0, 1.0, 0.0, -1.0, 0.0, 1.0, 3.0, 4.0, 3.0, 1.0),
        "Movies" to tenBand(4.0, 3.0, 1.0, 0.0, 0.0, 1.0, 2.0, 1.0, 1.0, 1.0),
        "Podcasts" to tenBand(-4.0, -3.0, -1.0, 0.0, 1.0, 2.0, 3.0, 2.0, 0.0, -1.0),
        "Study" to tenBand(0.0, 0.0, 0.0, 0.0, 0.0, -1.0, -1.0, -2.0, -2.0, -3.0),
    )

    fun settingsFor(name: String) = all.getValue(name).let { b ->
        DspSettings(preampDb = -max(0.0, b.maxOf { it.gainDb }), bands = b)
    }
}

/** Signal measurement helpers used by the tests and the in-app self-check. */
object Measure {
    fun sine(freq: Double, fs: Double, seconds: Double, amp: Double = 0.25): FloatArray {
        val n = (fs * seconds).toInt()
        return FloatArray(2 * n) { i -> (amp * sin(2 * PI * freq * (i / 2) / fs)).toFloat() }
    }
    fun rmsDb(buf: FloatArray, skipFrames: Int = 0): Double {
        var s = 0.0; var n = 0
        for (i in 2 * skipFrames until buf.size) { s += buf[i] * buf[i]; n++ }
        return 10 * log10(s / n)
    }
    fun peak(buf: FloatArray) = buf.maxOf { abs(it) }
}
