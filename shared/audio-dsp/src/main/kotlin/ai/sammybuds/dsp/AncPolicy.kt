package ai.sammybuds.dsp

/**
 * Smart ANC: picks Light, Medium or Deep cancelling from how loud the room is.
 * The T310 firmware has no adaptive mode; this adds one in software, using only the three
 * levels realme ships. Designed to change the buds rarely:
 *  - median of the last [window] measurements, so one door slam does nothing;
 *  - hysteresis between levels, so a room hovering at a threshold doesn't flip back and forth;
 *  - at least [minDwellMs] between changes.
 */
class AncPolicy(
    var sensitivityDb: Double = 0.0,        // + makes it reach Deep sooner
    val minDwellMs: Long = 60_000,
    val window: Int = 3,
) {
    enum class Level { LIGHT, MEDIUM, DEEP }

    private val samples = ArrayDeque<Double>()
    private var lastChangeAt = Long.MIN_VALUE / 2

    // Thresholds in approximate dB SPL (rising / falling).
    private val upMedium get() = 55.0 - sensitivityDb
    private val upDeep get() = 67.0 - sensitivityDb
    private val downMedium get() = 50.0 - sensitivityDb
    private val downDeep get() = 62.0 - sensitivityDb

    val median: Double? get() = if (samples.isEmpty()) null else samples.sorted()[samples.size / 2]

    /** Where the policy would sit for this loudness, given where it is now. */
    fun target(current: Level, db: Double): Level = when (current) {
        Level.LIGHT -> when { db >= upDeep -> Level.DEEP; db >= upMedium -> Level.MEDIUM; else -> Level.LIGHT }
        Level.MEDIUM -> when { db >= upDeep -> Level.DEEP; db < downMedium -> Level.LIGHT; else -> Level.MEDIUM }
        Level.DEEP -> when { db < downMedium -> Level.LIGHT; db < downDeep -> Level.MEDIUM; else -> Level.DEEP }
    }

    /** Feed one measurement; returns a level to write, or null to leave the buds alone. */
    fun offer(current: Level, db: Double, nowMs: Long): Level? {
        samples.addLast(db)
        while (samples.size > window) samples.removeFirst()
        if (samples.size < window) return null
        if (nowMs - lastChangeAt < minDwellMs) return null
        val t = target(current, median!!)
        if (t == current) return null
        lastChangeAt = nowMs
        return t
    }

    /** Call when the user (or another rule) changes the level by hand, so Smart ANC backs off. */
    fun userChanged(nowMs: Long) { lastChangeAt = nowMs }

    fun reset() { samples.clear(); lastChangeAt = Long.MIN_VALUE / 2 }
}
