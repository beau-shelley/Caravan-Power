package com.caravan.monitor

/**
 * The last 30 minutes of solar and load current for the Power tab's chart, like the
 * touchscreen's (one point every 10 s, 180 points). Kept on the phone in memory only,
 * from live states: while the data isn't live nothing is added, so the chart shows a
 * gap instead of carrying old numbers forward. Fixed-size arrays, nothing allocated per state.
 */
class PowerHistory {
    private val stamp = LongArray(POINTS) { Long.MIN_VALUE }  // which 10 s slot each entry is from (MIN = never)
    private val solar = FloatArray(POINTS)
    private val load = FloatArray(POINTS)

    /** A live state at wall-clock [nowMs]. A second state in the same 10 s replaces the first. */
    @Synchronized fun add(st: HubState, nowMs: Long) {
        val slot = nowMs / STEP_MS
        val i = Math.floorMod(slot, POINTS.toLong()).toInt()
        stamp[i] = slot
        solar[i] = st.sol.filter { it.on }.sumOf { it.a }.toFloat()
        // No battery reading = no load figure (the hub works it out from the shunt).
        load[i] = if (st.bat.on) st.bat.loadA.toFloat() else Float.NaN
    }

    /** Oldest first; null where there was no live data. */
    @Synchronized fun series(nowMs: Long): PowerSeries {
        val last = nowMs / STEP_MS
        val s = arrayOfNulls<Float>(POINTS)
        val l = arrayOfNulls<Float>(POINTS)
        for (k in 0 until POINTS) {
            val slot = last - (POINTS - 1) + k
            val i = Math.floorMod(slot, POINTS.toLong()).toInt()
            if (stamp[i] == slot) {
                s[k] = solar[i]
                l[k] = load[i].takeUnless { it.isNaN() }
            }
        }
        return PowerSeries(s.toList(), l.toList())
    }

    companion object {
        const val STEP_MS = 10_000L
        const val POINTS = 180
    }
}

/** One chart's worth of points, oldest first (null = no live data then). */
data class PowerSeries(val solar: List<Float?> = emptyList(), val load: List<Float?> = emptyList()) {
    val empty get() = solar.all { it == null } && load.all { it == null }
}
