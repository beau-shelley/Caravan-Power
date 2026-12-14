package com.trailerlevel.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tan

/** One reading from a level dongle (trailer-level/firmware). */
data class Reading(
    val sensorOk: Boolean,
    val zeroed: Boolean,
    val frontLearned: Boolean,
    val calibrating: Boolean,
    val pitch: Double,      // + front high
    val roll: Double,       // + left high
    val trackMm: Int,       // wheel centre to centre
    val hitchMm: Int,       // axle to hitch / jockey wheel
    val atMs: Long,
) {
    companion object {
        /** Older than this = not live: shown as "--", never as if it were current. */
        const val STALE_MS = 3000L

        /** 9 bytes LE: int16 pitch*100, int16 roll*100, flags, uint16 track, uint16 hitch. */
        fun parse(b: ByteArray, now: Long = System.currentTimeMillis()): Reading? {
            if (b.size < 9) return null
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            val f = b[4].toInt() and 0xFF
            return Reading(
                sensorOk = f and 1 != 0, zeroed = f and 2 != 0, frontLearned = f and 4 != 0, calibrating = f and 8 != 0,
                pitch = bb.getShort(0) / 100.0, roll = bb.getShort(2) / 100.0,
                trackMm = bb.getShort(5).toInt() and 0xFFFF, hitchMm = bb.getShort(7).toInt() and 0xFFFF, atMs = now,
            )
        }
    }
}

/** What to show, worked out from a reading. null angles = not live ("--"). */
data class LevelView(
    val pitch: Double?,
    val roll: Double?,
    val trackMm: Int,
    val hitchMm: Int,
    val zeroed: Boolean,
    val message: String?,
) {
    val live get() = pitch != null && roll != null
    val rollOk get() = roll != null && abs(roll) <= TOL
    val pitchOk get() = pitch != null && abs(pitch) <= TOL
    val level get() = live && zeroed && rollOk && pitchOk
    val wheelMm get() = roll?.let { (trackMm * abs(tan(Math.toRadians(it)))).roundToInt() } ?: 0
    /** + raise the hitch (jockey wheel up), - lower it. */
    val hitchAdj get() = pitch?.let { (-hitchMm * tan(Math.toRadians(it))).roundToInt() } ?: 0

    fun wheelLine() = when {
        !live -> "Wheels: --"
        rollOk -> "✓ Wheels level"
        else -> "${if (roll!! < 0) "Left" else "Right"} wheel: up $wheelMm mm"
    }
    fun wheelDetail() = if (!live) "" else "%.1f° %s".format(abs(roll!!), if (rollOk) "side to side" else if (roll < 0) "left low" else "right low")
    fun hitchLine() = when {
        !live -> "Hitch: --"
        pitchOk -> "✓ Hitch level"
        else -> "Hitch: ${if (hitchAdj > 0) "up" else "down"} ${abs(hitchAdj)} mm"
    }
    fun hitchDetail() = if (!live) "" else "%.1f° %s".format(abs(pitch!!), if (pitchOk) "front to back" else if (pitch > 0) "front high" else "front low")

    /** Changes only when something visible changes. */
    fun signature() = listOf(message, wheelLine(), hitchLine(), wheelDetail(), hitchDetail()).joinToString("|")

    companion object {
        const val TOL = 0.3  // degrees counted as level

        fun of(r: Reading?, phase: LevelBle.Phase, name: String?, now: Long = System.currentTimeMillis()): LevelView {
            val fresh = r != null && now - r.atMs < Reading.STALE_MS && r.sensorOk && !r.calibrating
            val msg = when {
                phase == LevelBle.Phase.NO_PERMISSION -> "Bluetooth permission needed."
                phase == LevelBle.Phase.BLUETOOTH_OFF -> "Turn on Bluetooth."
                phase == LevelBle.Phase.CONNECTING -> "Connecting to ${name ?: "level sensor"}…"
                r == null || phase != LevelBle.Phase.CONNECTED -> "Looking for a level sensor nearby…"
                !r.sensorOk -> "Sensor found, but its tilt sensor isn't answering."
                r.calibrating -> "Calibrating, keep still…"
                !fresh -> "Lost the level sensor, reconnecting…"
                !r.zeroed -> "Not calibrated: park level and press Set level."
                else -> null
            }
            return LevelView(if (fresh) r!!.pitch else null, if (fresh) r!!.roll else null,
                r?.trackMm ?: 1600, r?.hitchMm ?: 3000, r?.zeroed ?: false, msg)
        }
    }
}
