package com.caravan.monitor

/**
 * What the Android Auto screen shows: the home-screen widget's view ([WidgetView]) laid out
 * as the four short rows a car screen allows. Pure Kotlin, so it's unit-tested.
 *
 * No stale data: it's built from the same [WidgetView], which is all "--" unless live.
 */
data class CarRow(
    val title: String,
    /** Second line, "" for none. Coloured with [color] (ARGB) where the car allows it. */
    val text: String = "",
    val color: Long = WidgetColors.TEXT,
)

object CarModel {
    fun rows(v: WidgetView): List<CarRow> {
        val battery = if (v.live) {
            val net = v.net.takeIf { it != "--" }?.let { "  ·  $it" } ?: ""
            CarRow("Battery ${v.soc}$net", listOf(v.flow, v.time).filter { it.isNotEmpty() && it != "--" }.joinToString("  ·  "), v.flowColor)
        } else CarRow("Battery --")
        val tanks = CarRow("${v.water.label} ${v.water.value}  ·  ${v.gas.label} ${v.gas.value}")
        val temps = CarRow("${v.inside.label} ${v.inside.value}  ·  ${v.fridge.label} ${v.fridge.value}")
        val status = if (v.alerts.isNotEmpty()) CarRow("⚠ ${v.alerts}", v.status, v.alertColor)
            else CarRow(v.status, color = if (v.live) WidgetColors.MUTED else WidgetColors.WARN)
        return listOf(battery, tanks, temps, status)
    }

    /** Changes only when something on the car screen would change (so the car isn't redrawn for nothing). */
    fun signature(v: WidgetView): String =
        rows(v).joinToString("|") + "|" + v.socPct + "|" + v.socColor + "|" + Math.round(v.netFrac * 50)
}

/** The Android Auto Level screen: the same advice as the app's Level page. Pure, unit-tested. */
object CarLevel {
    /** [live]: the hub's data is live right now. Nothing old is shown otherwise. */
    fun rows(l: LevelData, live: Boolean): List<CarRow> = when {
        !live -> listOf(CarRow("No connection", "Level shows when the van's data is live", WidgetColors.WARN))
        !l.online -> listOf(CarRow("No tilt sensor reading", "The level comes from the sensor in the hub box", WidgetColors.WARN))
        else -> listOf(
            if (l.rollOk) CarRow("✓ Wheels level", "Side to side ${one(Math.abs(l.roll))}°", WidgetColors.LIME)
            else CarRow("${if (l.raiseLeft) "Left" else "Right"} wheel: up ${l.wheelMm} mm",
                "${one(Math.abs(l.roll))}° ${if (l.roll < 0) "left" else "right"} low", WidgetColors.WARN),
            if (l.pitchOk) CarRow("✓ Jockey level", "Front to back ${one(Math.abs(l.pitch))}°", WidgetColors.LIME)
            else CarRow("Jockey: ${if (l.jockeyAdj > 0) "up" else "down"} ${Math.abs(l.jockeyAdj)} mm",
                "${one(Math.abs(l.pitch))}° front ${if (l.pitch > 0) "high" else "low"}", WidgetColors.WARN),
            CarRow(when {
                l.level -> "Level. Chock the wheels and lower the stabilisers."
                !l.zeroed -> "Not calibrated. Set level in the app on level ground."
                else -> "Do the wheels first, then the jockey."
            }),
        )
    }

    /** Changes only when what's shown changes (angles to 0.1°). */
    fun signature(l: LevelData, live: Boolean): String =
        rows(l, live).joinToString("|") + "|" + Math.round(l.roll * 10) + "/" + Math.round(l.pitch * 10)

    private fun one(v: Double) = String.format(java.util.Locale.US, "%.1f", v)
}
