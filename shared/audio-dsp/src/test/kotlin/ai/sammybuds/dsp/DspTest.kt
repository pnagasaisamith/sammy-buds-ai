package ai.sammybuds.dsp

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DspTest {
    private val fs = 48000.0

    private fun measured(chain: DspChain, f: Double): Double {
        val x = Measure.sine(f, fs, 1.0)
        val ref = Measure.rmsDb(x, 24000)
        chain.process(x, x.size / 2)
        return Measure.rmsDb(x, 24000) - ref
    }

    @Test fun `peaking band boosts by its gain at the centre frequency, measured on a real sine`() {
        val chain = DspChain(fs, DspSettings(bands = listOf(Band(1000.0, 6.0, 1.0)), limiterCeilingDb = 0.0))
        assertEquals(6.0, measured(chain, 1000.0), 0.1)
        assertEquals(6.0, chain.responseDb(1000.0), 0.01)
        assertTrue(abs(measured(DspChain(fs, DspSettings(bands = listOf(Band(1000.0, 6.0, 1.0)))), 100.0)) < 0.5)
    }

    @Test fun `shelves move the right end of the spectrum`() {
        val low = DspChain(fs, DspSettings(bands = listOf(Band(150.0, 6.0, 0.707, FilterType.LOW_SHELF))))
        assertEquals(6.0, low.responseDb(20.0), 0.2)
        assertTrue(abs(low.responseDb(5000.0)) < 0.2)
        val high = DspChain(fs, DspSettings(bands = listOf(Band(6000.0, -6.0, 0.707, FilterType.HIGH_SHELF))))
        assertEquals(-6.0, high.responseDb(18000.0), 0.4)
    }

    @Test fun `analytic response matches the measured response for every preset`() {
        for ((name, _) in Presets.all) {
            for (f in doubleArrayOf(62.0, 1000.0, 8000.0)) {
                val s = Presets.settingsFor(name).copy(limiterCeilingDb = 0.0)
                val m = measured(DspChain(fs, s), f)
                assertEquals(DspChain(fs, s).responseDb(f), m, 0.3, "$name at $f Hz")
            }
        }
    }

    @Test fun `limiter keeps a +12 dB boost below full scale`() {
        val chain = DspChain(fs, DspSettings(preampDb = 12.0, limiterCeilingDb = -1.0))
        val x = Measure.sine(1000.0, fs, 1.0, amp = 0.9)
        chain.process(x, x.size / 2)
        assertTrue(Measure.peak(x.copyOfRange(9600, x.size)) <= 0.95f, "peak ${Measure.peak(x)}")
        assertEquals(0L, chain.clippedSamples)
    }

    @Test fun `balance and mono width`() {
        val x = Measure.sine(500.0, fs, 0.2)
        DspChain(fs, DspSettings(balance = 1.0)).process(x, x.size / 2)
        assertTrue((0 until x.size step 2).all { x[it] == 0f }, "full right balance silences left")
        val y = FloatArray(2000) { if (it % 2 == 0) 0.5f else -0.5f }
        DspChain(fs, DspSettings(stereoWidth = 0.0)).process(y, 1000)
        assertTrue(y.all { abs(it) < 1e-6 }, "width 0 sums an out-of-phase pair to silence")
    }

    @Test fun `twenty band grid is ascending and inside the audio band`() {
        assertEquals(20, Presets.TWENTY_BAND_HZ.size)
        assertTrue(Presets.TWENTY_BAND_HZ.toList().zipWithNext().all { (a, b) -> b > a } && Presets.TWENTY_BAND_HZ.last() <= 20000.0)
    }
}
