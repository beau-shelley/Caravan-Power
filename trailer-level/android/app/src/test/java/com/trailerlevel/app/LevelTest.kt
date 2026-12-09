package com.trailerlevel.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LevelTest {
    private fun packet(pitch: Int, roll: Int, flags: Int, track: Int, hitch: Int) = byteArrayOf(
        pitch.toByte(), (pitch shr 8).toByte(), roll.toByte(), (roll shr 8).toByte(), flags.toByte(),
        track.toByte(), (track shr 8).toByte(), hitch.toByte(), (hitch shr 8).toByte(),
    )

    @Test fun parsesDonglePacket() {
        val r = Reading.parse(packet(52, -125, 7, 1600, 3000), now = 5)!!
        assertEquals(0.52, r.pitch, 1e-9)
        assertEquals(-1.25, r.roll, 1e-9)
        assertTrue(r.sensorOk && r.zeroed && r.frontLearned && !r.calibrating)
        assertEquals(1600, r.trackMm)
        assertEquals(3000, r.hitchMm)
    }

    @Test fun shortPacketIgnored() = assertNull(Reading.parse(ByteArray(5)))

    @Test fun adviceMatchesPhonePage() {
        val v = LevelView(0.5, -0.8, 1600, 3000, true, null)
        assertEquals("Left wheel: up 22 mm", v.wheelLine())
        assertEquals("Hitch: down 26 mm", v.hitchLine())
    }

    @Test fun staleReadingShowsDashes() {
        val r = Reading.parse(packet(52, -125, 7, 1600, 3000), now = 1000)!!
        val v = LevelView.of(r, LevelBle.Phase.CONNECTED, "Camper", now = 1000 + Reading.STALE_MS + 1)
        assertEquals("Wheels: --", v.wheelLine())
        assertEquals("Hitch: --", v.hitchLine())
    }

    @Test fun liveReading() {
        val r = Reading.parse(packet(10, -20, 7, 1600, 3000), now = 1000)!!
        val v = LevelView.of(r, LevelBle.Phase.CONNECTED, "Camper", now = 1500)
        assertNull(v.message)
        assertTrue(v.level)
    }
}
