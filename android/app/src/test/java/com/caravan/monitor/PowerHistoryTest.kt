package com.caravan.monitor

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerHistoryTest {
    private fun state(solar: Double, load: Double, batOn: Boolean = true) = HubState.parse(JSONObject(
        """{"bat":{"on":$batOn,"src":3,"load":$load},"sol":[{"on":true,"ba":$solar,"cs":3},{"on":false,"ba":9}]}"""))

    @Test fun emptyUntilFed() {
        assertTrue(PowerHistory().series(1_000_000).empty)
    }

    @Test fun newestPointIsLastAndGapsStayNull() {
        val h = PowerHistory()
        val t0 = 10_000_000L
        h.add(state(20.0, 5.0), t0)
        h.add(state(30.0, 7.0), t0 + 30_000)  // nothing for 20 s in between
        val s = h.series(t0 + 30_000)
        assertEquals(PowerHistory.POINTS, s.solar.size)
        assertEquals(30f, s.solar.last()!!, 0.01f)   // offline controller not counted
        assertEquals(7f, s.load.last()!!, 0.01f)
        assertNull(s.solar[PowerHistory.POINTS - 2])
        assertEquals(20f, s.solar[PowerHistory.POINTS - 4]!!, 0.01f)
    }

    @Test fun olderThanThirtyMinutesDropsOut() {
        val h = PowerHistory()
        h.add(state(20.0, 5.0), 0)
        assertTrue(h.series(PowerHistory.STEP_MS * PowerHistory.POINTS).empty)
    }

    @Test fun noBatteryReadingMeansNoLoadPoint() {
        val h = PowerHistory()
        h.add(state(12.0, 99.0, batOn = false), 50_000)
        val s = h.series(50_000)
        assertEquals(12f, s.solar.last()!!, 0.01f)
        assertNull(s.load.last())
    }

    @Test fun parsesChargeStateAndSource() {
        val st = state(1.0, 1.0)
        assertEquals(3, st.bat.src)
        assertEquals("Bulk", Solar.chargeStateName(st.sol[0].cs))
        assertEquals(-1.0, st.sol[0].pv, 0.0)
    }
}
