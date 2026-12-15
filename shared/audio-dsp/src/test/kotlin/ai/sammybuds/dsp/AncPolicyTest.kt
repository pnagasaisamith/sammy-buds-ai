package ai.sammybuds.dsp

import ai.sammybuds.dsp.AncPolicy.Level.DEEP
import ai.sammybuds.dsp.AncPolicy.Level.LIGHT
import ai.sammybuds.dsp.AncPolicy.Level.MEDIUM
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AncPolicyTest {
    @Test fun needsAFullWindowBeforeActing() {
        val p = AncPolicy()
        assertNull(p.offer(LIGHT, 80.0, 0))
        assertNull(p.offer(LIGHT, 80.0, 20_000))
        assertEquals(DEEP, p.offer(LIGHT, 80.0, 40_000))
    }

    @Test fun oneLoudSpikeDoesNothing() {
        val p = AncPolicy()
        p.offer(LIGHT, 40.0, 0); p.offer(LIGHT, 40.0, 1); assertNull(p.offer(LIGHT, 95.0, 2))
    }

    @Test fun hysteresisHoldsNearAThreshold() {
        val p = AncPolicy()
        assertEquals(DEEP, p.target(DEEP, 64.0))         // below the rising Deep threshold, still Deep
        assertEquals(MEDIUM, p.target(DEEP, 61.0))       // below the falling Deep threshold
        assertEquals(LIGHT, p.target(DEEP, 45.0))
        assertEquals(MEDIUM, AncPolicy().target(MEDIUM, 66.0))   // below the rising Deep threshold
        assertEquals(MEDIUM, AncPolicy().target(MEDIUM, 51.0))   // above the falling Light threshold
        assertEquals(LIGHT, AncPolicy().target(MEDIUM, 49.0))
    }

    @Test fun waitsTheDwellTimeBetweenChanges() {
        val p = AncPolicy(minDwellMs = 60_000)
        repeat(3) { p.offer(LIGHT, 80.0, it * 1000L) }       // -> DEEP at t=2000
        repeat(3) { assertNull(p.offer(DEEP, 30.0, 10_000L + it * 1000)) }
        assertEquals(LIGHT, p.offer(DEEP, 30.0, 70_000))
    }

    @Test fun sensitivityShiftsThresholds() {
        assertEquals(LIGHT, AncPolicy().target(LIGHT, 53.0))
        assertEquals(MEDIUM, AncPolicy(sensitivityDb = 5.0).target(LIGHT, 53.0))
    }

    @Test fun userChangePausesSmartAnc() {
        val p = AncPolicy(minDwellMs = 60_000)
        p.userChanged(0)
        repeat(3) { assertNull(p.offer(LIGHT, 80.0, 1000L * it)) }
        assertEquals(DEEP, p.offer(LIGHT, 80.0, 61_000))
    }
}
