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
