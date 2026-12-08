package com.caravan.monitor.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerLevelTest {
    // Packet as sent by trailer-level/firmware: pitch 0.52, roll -1.25, flags 1|2|4, track 1600, hitch 3000.
    private fun packet(pitch: Int, roll: Int, flags: Int, track: Int, hitch: Int) = byteArrayOf(
        pitch.toByte(), (pitch shr 8).toByte(), roll.toByte(), (roll shr 8).toByte(), flags.toByte(),
        track.toByte(), (track shr 8).toByte(), hitch.toByte(), (hitch shr 8).toByte(),
    )

    @Test fun parsesDonglePacket() {
        val r = TrailerBle.parse(packet(52, -125, 7, 1600, 3000), now = 5)!!
        assertEquals(0.52, r.pitch, 1e-9)
        assertEquals(-1.25, r.roll, 1e-9)
        assertTrue(r.sensorOk && r.zeroed && r.frontLearned && !r.calibrating)
        assertEquals(1600, r.trackMm)
        assertEquals(3000, r.hitchMm)
    }

    @Test fun shortPacketIgnored() = assertNull(TrailerBle.parse(ByteArray(5)))

    @Test fun adviceMatchesPhonePage() {
        // Same numbers as the phone page demo screenshot: 0.8 deg left low, 0.5 deg front high.
        val v = LevelView("Trailer level", 0.5, -0.8, 1600, 3000, "Hitch", true, null)
        assertEquals("Left wheel: up 22 mm", v.wheelLine())
        assertEquals("Hitch: down 26 mm", v.frontLine())
    }

    @Test fun notLiveShowsDashes() {
        val v = LevelView("Trailer level", null, null, 1600, 3000, "Hitch", true, "Looking")
        assertEquals("Wheels: --", v.wheelLine())
        assertEquals("Hitch: --", v.frontLine())
    }

    @Test fun withinToleranceIsLevel() {
        val v = LevelView("Caravan level", 0.2, -0.3, 1900, 4500, "Jockey", true, null)
        assertEquals("✓ Wheels level", v.wheelLine())
        assertEquals("✓ Jockey level", v.frontLine())
    }
}
