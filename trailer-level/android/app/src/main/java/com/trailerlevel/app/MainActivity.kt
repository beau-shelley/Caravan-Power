package com.trailerlevel.app

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sqrt

private val Bg = Color(0xFF0E0F10)
private val CardC = Color(0xFF1E2124)
private val Tile = Color(0xFF2A2E32)
private val Line = Color(0xFF34383C)
private val TextC = Color(0xFFECEEEA)
private val Muted = Color(0xFF9EA4A6)
private val Ok = Color(0xFF8FDB3A)
private val Warn = Color(0xFFF59E0B)
private val Bad = Color(0xFFEF4444)
private val Accent = Color(0xFFA3E635)

class MainActivity : ComponentActivity() {
    private val ble get() = TrailerLevelApp.instance.ble

    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ble.restart() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = CardC)) {
                Surface(Modifier.fillMaxSize(), color = Bg) {
                    LevelScreen(ble,
                        onAllow = { askPerms.launch(LevelBle.permissions().toTypedArray()) },
                        onBluetoothOn = { runCatching { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } })
                }
            }
        }
        if (!ble.hasPermission()) askPerms.launch(LevelBle.permissions().toTypedArray())
    }

    override fun onStart() { super.onStart(); ble.acquire() }
    override fun onStop() { ble.release(); super.onStop() }
}

@Composable
private fun LevelScreen(ble: LevelBle, onAllow: () -> Unit, onBluetoothOn: () -> Unit) {
    val phase by ble.phase.collectAsStateWithLifecycle()
    val reading by ble.reading.collectAsStateWithLifecycle()
    val nearby by ble.nearby.collectAsStateWithLifecycle()
    val current by ble.current.collectAsStateWithLifecycle()
    val linkRssi by ble.linkRssi.collectAsStateWithLifecycle()
    val longRange by ble.longRange.collectAsStateWithLifecycle()
    // Re-check staleness every second even if no new reading arrives.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val name = ble.displayName(current)
    val v = LevelView.of(reading, phase, name, maxOf(now, reading?.atMs ?: 0))
    var ask by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Trailer Level", color = TextC, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            val (t, c) = when (phase) {
                LevelBle.Phase.CONNECTED -> (name ?: "Connected") to Ok
                LevelBle.Phase.CONNECTING -> "Connecting…" to Warn
                LevelBle.Phase.SEARCHING -> "Searching…" to Muted
                LevelBle.Phase.BLUETOOTH_OFF -> "Bluetooth off" to Bad
                LevelBle.Phase.NO_PERMISSION -> "No permission" to Bad
            }
            Text(t, color = c, fontSize = 13.sp, modifier = Modifier.background(Tile, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp))
        }
        if (phase == LevelBle.Phase.NO_PERMISSION) Btn("Allow Bluetooth", primary = true, onClick = onAllow)
        if (phase == LevelBle.Phase.BLUETOOTH_OFF) Btn("Turn on Bluetooth", primary = true, onClick = onBluetoothOn)

        Card {
            Bubble(v, Modifier.fillMaxWidth().aspectRatio(1f))
            Text(v.message ?: if (v.level) "✓ Level" else "Adjust:", color = if (v.level) Ok else Muted, fontSize = 15.sp)
            Text(v.wheelLine(), color = TextC, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            if (v.live) Text(v.wheelDetail(), color = Muted, fontSize = 13.sp)
            Text(v.hitchLine(), color = TextC, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            if (v.live) Text(v.hitchDetail(), color = Muted, fontSize = 13.sp)
        }

        val connected = phase == LevelBle.Phase.CONNECTED
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Set level", Modifier.weight(1f), enabled = connected) { ask = "zero" }
            Btn("Learn front", Modifier.weight(1f), enabled = connected && reading?.zeroed == true) { ask = "front" }
        }

        Card {
            Text("Level sensors nearby", color = Muted, fontSize = 12.sp)
            if (nearby.isEmpty() && current == null) Text("None found yet. Plug the sensor in and keep it within a few metres.", color = Muted, fontSize = 14.sp)
            val list = (nearby.map { it.address } + listOfNotNull(current)).distinct()
            list.forEach { addr ->
                val d = nearby.firstOrNull { it.address == addr }
                val isCur = addr == current
                val rssi = if (isCur && linkRssi != null) linkRssi else d?.rssi
                Row(
                    Modifier.fillMaxWidth().background(if (isCur) Tile else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { ble.choose(addr) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(ble.displayName(addr) ?: addr, color = TextC, fontSize = 16.sp)
                        Text(
                            (if (isCur) (if (connected) "Connected" else "Connecting…") else "Tap to use") +
                                (rssi?.let { " · signal ${bars(it)} ($it dBm)" } ?: "") +
                                (if (isCur && longRange) " · long range" else "") +
                                (if (ble.nickname(addr) != null) " · ${d?.name ?: ""}" else ""),
                            color = Muted, fontSize = 12.sp)
                    }
                    TextButton(onClick = { rename = addr }) { Text("Rename", color = Accent) }
                }
            }
        }

        Dims(reading, enabled = connected) { t, h -> ble.send("dims:$t,$h") }

        Card {
            Text("How to calibrate (once per trailer)", color = TextC, fontWeight = FontWeight.SemiBold)
            Text("1. Set level: park on ground you've checked with a spirit level and press Set level. The sensor can stick out of the USB port at any angle.", color = Muted, fontSize = 13.sp)
            Text("2. Learn front: raise the front 2-3 cm with the jockey wheel and press Learn front.", color = Muted, fontSize = 13.sp)
            Text("Range: check the signal above with the phone where it sits while driving. \"weak\" still works; \"very weak\" may drop out, so try another USB port nearer the front.", color = Muted, fontSize = 13.sp)
            Text("It's saved inside the sensor, so unplugging doesn't lose it. Redo both if you move it to another USB port.", color = Muted, fontSize = 13.sp)
            Btn("Reset calibration", enabled = connected) { ask = "reset" }
        }
    }

    ask?.let { cmd ->
        val text = when (cmd) {
            "zero" -> "Is the trailer exactly level right now (checked with a spirit level)? Keep still for 2 seconds after pressing OK."
            "front" -> "Raise the front 2-3 cm higher than level (jockey wheel), then press OK. Keep still for 2 seconds."
            else -> "Forget this sensor's level calibration?"
        }
        AlertDialog(onDismissRequest = { ask = null }, text = { Text(text) },
            confirmButton = { TextButton(onClick = { ble.send(cmd); ask = null }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Cancel") } })
    }
    rename?.let { addr ->
        var t by remember(addr) { mutableStateOf(ble.nickname(addr) ?: "") }
        AlertDialog(onDismissRequest = { rename = null }, title = { Text("Name this sensor") },
            text = { OutlinedTextField(t, { t = it.take(20) }, singleLine = true, placeholder = { Text("e.g. Camper trailer") }) },
            confirmButton = { TextButton(onClick = { ble.setNickname(addr, t); rename = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("Cancel") } })
    }
}

fun bars(rssi: Int) = when {
    rssi > -60 -> "strong"
    rssi > -75 -> "good"
    rssi > -88 -> "weak"
    else -> "very weak"
}

@Composable
private fun Dims(r: Reading?, enabled: Boolean, onSave: (Int, Int) -> Unit) {
    var track by remember { mutableStateOf("") }
    var hitch by remember { mutableStateOf("") }
    LaunchedEffect(r?.trackMm, r?.hitchMm) {
        if (r != null && track.isEmpty()) track = r.trackMm.toString()
        if (r != null && hitch.isEmpty()) hitch = r.hitchMm.toString()
    }
    Card {
        Text("Trailer size (for the mm advice)", color = Muted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(track, { track = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f),
                label = { Text("Wheel centres mm") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(hitch, { hitch = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f),
                label = { Text("Axle to hitch mm") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        val t = track.toIntOrNull()
        val h = hitch.toIntOrNull()
        Btn("Save size", enabled = enabled && t != null && t in 500..4000 && h != null && h in 300..15000) { onSave(t!!, h!!) }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(CardC, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp), content = content,
    )
}

@Composable
private fun Btn(text: String, modifier: Modifier = Modifier.fillMaxWidth(), primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier.height(52.dp), enabled = enabled, shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (primary) Accent else Tile, contentColor = if (primary) Color(0xFF05202A) else TextC)) {
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

/** Bubble level seen from above, front up. The bubble floats to the high side. */
@Composable
private fun Bubble(v: LevelView, modifier: Modifier) {
    Canvas(modifier) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension / 2 * 0.95f
        for (k in listOf(1f, 0.66f, 0.33f)) drawCircle(Line, r * k, c, style = Stroke(3f))
        drawCircle(Ok, r * 0.16f, c, style = Stroke(3f))
        drawLine(Line, Offset(c.x - r, c.y), Offset(c.x + r, c.y), 2f)
        drawLine(Line, Offset(c.x, c.y - r), Offset(c.x, c.y + r), 2f)
        val body = Color(0xFF64748B)
        val w = r * 0.38f
        val top = c.y - r * 0.35f
        drawRoundRect(body, Offset(c.x - w, top), androidx.compose.ui.geometry.Size(2 * w, r * 0.9f),
            androidx.compose.ui.geometry.CornerRadius(12f), style = Stroke(4f))
        drawPath(Path().apply { moveTo(c.x - w * 0.5f, top); lineTo(c.x, top - r * 0.32f); lineTo(c.x + w * 0.5f, top) }, body, style = Stroke(4f))
        if (v.live) {
            val pxPerDeg = r / 3f  // 3 degrees at the outer ring
            var bx = (-v.roll!! * pxPerDeg).toFloat()
            var by = (-v.pitch!! * pxPerDeg).toFloat()
            val d = sqrt(bx * bx + by * by)
            val lim = r * 0.92f
            if (d > lim) { bx *= lim / d; by *= lim / d }
            val col = when {
                v.rollOk && v.pitchOk -> Ok
                abs(v.roll) < 1 && abs(v.pitch) < 1 -> Warn
                else -> Bad
            }
            drawCircle(col, r * 0.12f, Offset(c.x + bx, c.y + by))
        }
    }
}
