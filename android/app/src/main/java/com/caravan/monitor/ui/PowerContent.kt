package com.caravan.monitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caravan.monitor.Battery
import com.caravan.monitor.Conn
import com.caravan.monitor.ConnStatus
import com.caravan.monitor.DataAge
import com.caravan.monitor.HubState
import com.caravan.monitor.Meta
import com.caravan.monitor.Outlook
import com.caravan.monitor.PowerSeries
import com.caravan.monitor.Solar
import com.caravan.monitor.SolarDay
import com.caravan.monitor.SolarOutlook
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Power tab: the touchscreen's Power page on the phone. Battery detail from the
 * SmartShunt, each charger on its own (solar controllers with their charge state, the
 * mains chargers only while the hub sees them charging), loads, and the last 30 minutes
 * of solar and load current. Read-only; nothing here sends commands.
 */
@Composable
fun PowerContent(
    state: HubState?,
    meta: Meta,
    status: ConnStatus,
    onOpenSetup: () -> Unit,
    /** Not live: a "No connection" banner and everything below greyed out. */
    age: DataAge = DataAge(),
    outlook: Outlook = Outlook(),
    history: PowerSeries = PowerSeries(),
    /** The hub's solar log once asked for (null = not loaded yet). */
    solarLog: List<SolarDay>? = null,
    onLoadSolarLog: () -> Unit = {},
) {
    val stale = !age.live && state != null
    Column(Modifier.fillMaxSize()) {
    if (stale) Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp)) { NoConnectionBanner(age, status, onOpenSetup) }
    Column(
        Modifier.fillMaxWidth().weight(1f).greyedOut(stale).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val s = state
        val sub = listOfNotNull(
            meta.batteryAh.takeIf { it > 0 }?.let { "$it Ah bank" },
            s?.bat?.src?.takeIf { it != 0 }?.let { Battery.sourceName(it) },
        ).joinToString(" · ")
        ScreenHeader("Power", sub,
            if (stale || s == null || status.conn != Conn.CONNECTED) null else if (status.cloud) "Live · via cloud" else "Live")
        if (s == null) {
            SectionCard("Power", Accent.battery) { Hint(status.detail.ifBlank { "Not connected to the hub" }) }
            return@Column
        }
        BatteryDetailCard(s, meta, outlook)
        s.sf?.let { SunCard(it, s.bat, solarLog, onLoadSolarLog) }
        // Only sources that are charging are shown (Beau 2026-12-13): no Solar card at night.
        if (s.sol.any { it.charging }) ChargingCard(s, meta)
        if (s.bat.acOn) MainsCard(s.bat)
        LoadsCard(s.bat)
        ChartCard(history, stale)
    }
    }
}

@Composable
private fun BatteryDetailCard(s: HubState, meta: Meta, outlook: Outlook) {
    val b = s.bat
    val charging = b.on && b.a > 0.3
    val using = b.on && b.a < -0.3
    val soc = if (b.on) socColor(b.soc) else Accent.muted
    SectionCard("Battery", Accent.battery, icon = Icons.Filled.BatteryChargingFull,
        inner = Modifier.cornerGlow(soc, if (b.on) 0.14f else 0f, atX = 0.15f, atY = 0f, radius = 150.dp),
        trailing = {
            if (!b.on) Pill("No reading", Accent.muted)
            else Pill(when { charging -> "Charging"; using -> "Using"; else -> "Resting" },
                when { charging -> Accent.battery; using -> Accent.warn; else -> Accent.muted })
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // White tick = how low it can go tonight and still be full by sunset (from the hub's solar learning).
            // The ring with the mark % under it (Beau 2026-12-21).
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                RingGauge(if (b.on) b.soc / 100.0 else 0.0, soc, Modifier.size(96.dp), stroke = 9.dp, spark = charging,
                    mark = s.sf?.takeIf { b.on && it.markPct < 100 }?.let { it.markPct / 100.0 }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (b.on) GradText("${Math.round(b.soc)}%", soc, 25.sp)
                        else Text("--", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Accent.muted)
                        Text("charge", style = MaterialTheme.typography.labelSmall, color = Accent.muted)
                    }
                }
                s.sf?.takeIf { b.on && it.markPct < 100 }?.let {
                    Text("Target charge ${it.markPct}%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = Accent.white)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(if (!b.on) "Net" else if (b.a < 0) "Net from battery" else "Net into battery",
                    style = MaterialTheme.typography.labelMedium, color = Accent.muted)
                GradValue(if (b.on) signed(b.a) else "--", "A", if (charging || using) netColor(b.a) else Surfaces.text, 30.sp)
                Spacer(Modifier.height(2.dp))
                Text(if (b.on) outlook.battery ?: ttgText(b.a, b.ttgMin) else "No reading from the battery monitor",
                    style = MaterialTheme.typography.bodyMedium, color = Accent.muted, maxLines = 2)
            }
        }
        Spacer(Modifier.height(10.dp))
        ChipRow {
            DetailChip("Voltage", if (b.on) "${fmt2(b.v)} V" else "-- V", Modifier.weight(1f))
            // Amp-hours left in the bank, from the hub's % and the size set in Admin.
            DetailChip("Stored", if (b.on && meta.batteryAh > 0) "${Math.round(b.soc / 100.0 * meta.batteryAh)} Ah" else "-- Ah", Modifier.weight(1f))
            DetailChip("Power", if (b.on) "${signedInt(b.a * b.v)} W" else "-- W", Modifier.weight(1f))
        }
    }
}

/**
 * Solar learning: the next sunny day's forecast, what the panels should put back, and how low
 * the battery can go tonight and still be full by sunset (the white tick on the Battery ring).
 * The hub learns the forecast-to-harvest ratio from its own daily log; the log shows on demand.
 */
@Composable
private fun SunCard(sf: SolarOutlook, b: Battery, log: List<SolarDay>?, onLoadLog: () -> Unit) {
    var showLog by remember { mutableStateOf(false) }
    val below = b.on && sf.markPct < 100 && b.soc < sf.markPct - 0.5
    SectionCard(if (sf.forToday) "Today's sun" else "Tomorrow's sun", Accent.solar, icon = Icons.Filled.WbSunny,
        inner = Modifier.cornerGlow(Accent.solar, 0.08f, radius = 120.dp),
        trailing = {
            if (sf.guess) Pill("Learning · ${sf.days} of 3 days", Accent.muted)
            else Pill("Learned · ${sf.days} days", Accent.solar)
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GradValue(if (sf.markPct >= 100) "Full" else "${sf.markPct}", if (sf.markPct >= 100) "" else "%",
                if (below) Accent.warn else Accent.battery, 30.sp)
            Spacer(Modifier.width(12.dp))
            Text(when {
                    sf.markPct >= 100 -> "Not enough sun ${if (sf.forToday) "today" else "tomorrow"} to top up: keep the battery as full as you can."
                    below -> "Already below the mark: the sun may not fill it by sunset."
                    sf.forToday -> "Lowest it can go before sunrise and still be full by sunset."
                    else -> "Safe to run down to tonight and still be full by sunset tomorrow."
                }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Accent.muted, maxLines = 3)
        }
        Spacer(Modifier.height(10.dp))
        ChipRow {
            DetailChip("Sun forecast", "${fmt1(sf.fcMJ)} MJ/m²", Modifier.weight(1f), Accent.solar)
            DetailChip("Expect in", "+${fmt1(sf.expectWh / 1000.0)} kWh", Modifier.weight(1f), Accent.battery)
            DetailChip("Day use", "${fmt1(sf.loadWh / 1000.0)} kWh", Modifier.weight(1f), Accent.load)
        }
        Spacer(Modifier.height(6.dp))
        if (sf.markPct < 100) Hint("After sunset the hub sends a phone alert if the battery falls to this mark.")
        if (sf.todayWh > 0) Hint("Panels have put in ${fmt1(sf.todayWh / 1000.0)} kWh so far today.")
        Hint(if (sf.guess) "Uses a rough guess of ${sf.ratio} Wh per MJ/m² until 3 good days are logged. Counts on 85 % of the forecast, never below 20 %."
             else "Your panels make about ${sf.ratio} Wh per MJ/m² of forecast sun. Counts on 85 % of the forecast, never below 20 %.")
        TextButton(onClick = { showLog = !showLog; if (showLog) onLoadLog() }) {
            Text(if (showLog) "Hide log" else "Show log")
        }
        if (showLog) SolarLogList(log)
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

@Composable
private fun SolarLogList(log: List<SolarDay>?) {
    when {
        log == null -> Hint("Asking the hub...")
        log.isEmpty() -> Hint("Nothing logged yet. A day is added at dusk.")
        else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            log.takeLast(14).asReversed().forEach { d ->
                val note = listOfNotNull(
                    if (d.mains) "Shore power" else null,
                    if (d.fullEarly) "Full early" else null,
                    if (d.partial) "Part day" else null,
                ).joinToString(" · ")
                Column(Modifier.fillMaxWidth().chip(radius = 12.dp).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(d.date.format(dayFmt), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text("${fmt1(d.harvWh / 1000.0)} kWh", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Accent.solar)
                    }
                    Text(listOfNotNull(
                            if (d.fcMJ > 0) "forecast ${fmt1(d.fcMJ)} MJ/m²" else "no forecast",
                            d.ratio?.let { "$it Wh/MJ" },
                            "use ${fmt1(d.loadWh / 1000.0)} kWh",
                            if (d.soc0 <= 100 && d.soc1 <= 100) "${d.soc0}% → ${d.soc1}%" else null,
                            note.ifEmpty { null },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = if (d.ratio == null) Accent.muted.copy(alpha = 0.7f) else Accent.muted)
                }
            }
            Hint("Greyed days (full early, shore power, part day) aren't used for learning.")
        }
    }
}

/** One sunk-in tile: small label over a bold value. */
@Composable
private fun DetailChip(label: String, value: String, modifier: Modifier, color: Color = Surfaces.text) {
    Column(modifier.chip(radius = 12.dp).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Accent.muted, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
    }
}

@Composable
private fun ChargingCard(s: HubState, meta: Meta) {
    val total = s.sol.filter { it.on }.sumOf { it.a }
    val making = total >= 0.3
    SectionCard("Solar", Accent.solar, icon = Icons.Filled.WbSunny,
        inner = Modifier.cornerGlow(Accent.solar, if (making) 0.16f else 0.04f, radius = 110.dp),
        trailing = {
            Text("${fmt1(total)} A · ${s.sol.filter { it.on }.sumOf { it.w }.toInt()} W",
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (making) Accent.solar else Accent.muted)
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Only controllers putting charge in get a tile; idle and offline ones are hidden, as on Home.
            s.sol.forEachIndexed { i, p -> if (p.charging) SolarTile(meta.solarNames.getOrElse(i) { "Solar ${i + 1}" }, p, total) }
        }
    }
}

/** Putting charge in: same rule as Home's solar rows (and the touchscreen hiding 0 W rows). */
private val Solar.charging get() = on && (a >= 0.3 || w >= 5)

/** Colour of a charge state, as on the touchscreen: bulk yellow, absorption lime, float green. */
private fun stateColor(p: Solar) = when {
    p.err != 0 || p.cs == 2 -> Accent.alarm
    p.cs == 3 -> Accent.solar
    p.cs == 4 -> Accent.lime
    p.cs == 5 -> Accent.battery
    else -> Accent.muted
}

@Composable
private fun SolarTile(name: String, p: Solar, total: Double) {
    val hasTotals = p.yieldKwh > 0 || p.peakW > 0
    Column(Modifier.fillMaxWidth().chip(radius = 14.dp).alpha(if (p.on) 1f else 0.6f).padding(horizontal = 12.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!p.on) Pill("Offline", Accent.muted)
            else Pill(if (p.err != 0) "Error ${p.err}" else Solar.chargeStateName(p.cs), stateColor(p))
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            if (p.on) GradValue(fmt1(p.a), "A", if (p.a >= 0.3) Accent.solar else Accent.muted, 24.sp)
            else Text("-- A", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Accent.muted)
            Spacer(Modifier.width(10.dp))
            // Watts and the day's totals are secondary: amps are what goes into the battery.
            Text(if (p.on) listOfNotNull(
                    "${p.w.toInt()} W",
                    if (p.pv > 0) "panel ${fmt1(p.pv)} V" else null,
                    // The roof comes through the BMPRO, which gives no day totals: leave them off rather than show 0.
                    if (hasTotals) "${fmt2(p.yieldKwh)} kWh today" else null,
                    if (hasTotals) "peak ${p.peakW.toInt()} W" else null,
                ).joinToString(" · ") else "Not heard from",
                Modifier.weight(1f).padding(bottom = 3.dp), style = MaterialTheme.typography.bodySmall, color = Accent.muted,
                maxLines = 2)
        }
        if (p.on && total > 0.3) {
            Spacer(Modifier.height(6.dp))
            GradBar(p.a / total, Accent.solar, height = 5.dp)
        }
    }
}

/** Only while the hub sees the 2 x 60 A chargers charging (same rule as Home and the touchscreen). */
@Composable
private fun MainsCard(b: Battery) {
    SectionCard("Mains chargers", Accent.mains, icon = Icons.Filled.ElectricalServices,
        inner = Modifier.cornerGlow(Accent.mains, 0.14f, radius = 110.dp),
        trailing = { Pill("Charging", Accent.mains) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GradValue("${b.acA.toInt()}", "A", Accent.mains, 28.sp)
            Spacer(Modifier.width(12.dp))
            Text("2 × 60 A chargers on shore power. Worked out from the battery monitor, not measured.",
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Accent.muted)
        }
    }
}

@Composable
private fun LoadsCard(b: Battery) {
    SectionCard("Loads and charge", Accent.load, icon = Icons.Filled.Power) {
        ChipRow {
            DetailChip("Charge in", if (b.on) "${fmt1(b.chargeA)} A" else "-- A", Modifier.weight(1f), Accent.battery)
            DetailChip("Loads", if (b.on) "${fmt1(b.loadA)} A" else "-- A", Modifier.weight(1f), Accent.load)
            DetailChip("Load power", if (b.on) "${Math.round(b.loadA * b.v)} W" else "-- W", Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Hint("The shunt measures the net only; loads are worked out from it and the chargers.")
    }
}

@Composable
private fun ChartCard(h: PowerSeries, stale: Boolean) {
    SectionCard("Last 30 min", Accent.solar, icon = Icons.Filled.ShowChart,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LegendDot(Accent.solar); Text(" Solar  ", style = MaterialTheme.typography.labelMedium, color = Accent.muted)
                LegendDot(Accent.load); Text(" Loads", style = MaterialTheme.typography.labelMedium, color = Accent.muted)
            }
        },
    ) {
        if (h.empty) {
            Hint(if (stale) "No live data." else "Fills in while the app has live data (one point every 10 s).")
            return@SectionCard
        }
        // Same scale as the touchscreen: keep the biggest value in view, in 20 A steps.
        val peak = (h.solar + h.load).maxOf { it ?: 0f }.coerceAtLeast(20f)
        val ymax = (((peak * 1.1f).toInt() / 20) + 1) * 20
        Row(Modifier.fillMaxWidth().height(150.dp)) {
            Column(Modifier.fillMaxHeight().padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
                for (k in 4 downTo 0) Text("${ymax * k / 4}", style = MaterialTheme.typography.labelSmall, color = Accent.muted)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 7.dp)) {
                val grid = Color.White.copy(alpha = 0.08f)
                for (k in 0..4) {
                    val y = size.height * k / 4
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }
                fun line(pts: List<Float?>, color: Color) {
                    if (pts.size < 2) return
                    val dx = size.width / (pts.size - 1)
                    val path = Path()
                    var pen = false
                    pts.forEachIndexed { i, v ->
                        if (v == null) { pen = false; return@forEachIndexed }
                        val x = i * dx
                        val y = size.height * (1f - (v.coerceAtLeast(0f) / ymax).coerceAtMost(1f))
                        if (pen) path.lineTo(x, y) else path.moveTo(x, y)
                        pen = true
                    }
                    drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                line(h.load, Accent.load)
                line(h.solar, Accent.solar)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, top = 2.dp)) {
            Text("30 min ago", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Accent.muted)
            Text("now", style = MaterialTheme.typography.labelSmall, color = Accent.muted)
        }
    }
}

@Composable
private fun LegendDot(c: Color) = Box(Modifier.size(8.dp).background(c, RoundedCornerShape(50)))

private fun signedInt(v: Double) = Math.round(v).let { (if (it > 0) "+" else "") + it }
