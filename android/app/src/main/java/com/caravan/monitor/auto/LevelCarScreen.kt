package com.caravan.monitor.auto

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.caravan.monitor.CaravanApp
import com.caravan.monitor.Conn
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.tan

/** What the car screen shows, already worked out. null fields = not live ("--"). */
data class LevelView(
    val title: String,
    val pitch: Double?,     // + front high
    val roll: Double?,      // + left high
    val trackMm: Int,
    val frontMm: Int,       // axle to hitch / jockey wheel
    val frontName: String,  // "Hitch" or "Jockey"
    val zeroed: Boolean,
    val message: String?,   // shown instead of the advice when not live / not calibrated
) {
    val live get() = pitch != null && roll != null
    val rollOk get() = roll != null && abs(roll) <= TOL
    val pitchOk get() = pitch != null && abs(pitch) <= TOL
    val wheelMm get() = roll?.let { (trackMm * abs(tan(Math.toRadians(it)))).roundToInt() } ?: 0
    val frontAdj get() = pitch?.let { (-frontMm * tan(Math.toRadians(it))).roundToInt() } ?: 0

    fun wheelLine() = when {
        !live -> "Wheels: --"
        rollOk -> "✓ Wheels level"
        else -> "${if (roll!! < 0) "Left" else "Right"} wheel: up $wheelMm mm"
    }
    fun wheelDetail() = if (!live) "" else "%.1f° %s".format(abs(roll!!), if (rollOk) "side to side" else if (roll < 0) "left low" else "right low")
    fun frontLine() = when {
        !live -> "$frontName: --"
        pitchOk -> "✓ $frontName level"
        else -> "$frontName: ${if (frontAdj > 0) "up" else "down"} ${abs(frontAdj)} mm"
    }
    fun frontDetail() = if (!live) "" else "%.1f° %s".format(abs(pitch!!), if (pitchOk) "front to back" else if (pitch > 0) "front high" else "front low")

    /** Changes only when something visible changes, so the car isn't asked to redraw for nothing. */
    fun signature() = listOf(title, message, wheelLine(), frontLine(), wheelDetail(), frontDetail(),
        roll?.let { (it * 10).roundToInt() }, pitch?.let { (it * 10).roundToInt() }).joinToString("|")

    companion object { const val TOL = 0.3 }
}

class LevelCarScreen(car: CarContext) : Screen(car) {
    private enum class Mode { TRAILER, CARAVAN }

    private val ble = TrailerBle(car)
    private val app = CaravanApp.instance
    private var mode = Mode.TRAILER
    private var lastSig = ""
    private val tick = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            val sig = view().signature() + ble.phase.value
            if (sig != lastSig) invalidate()  // same template type: counts as a refresh, not a new step
            tick.postDelayed(this, 500)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (mode == Mode.TRAILER) ble.start()
                tick.post(refresh)
            }
            override fun onStop(owner: LifecycleOwner) {
                tick.removeCallbacks(refresh)
                ble.stop()
            }
        })
    }

    private fun view(): LevelView = if (mode == Mode.TRAILER) trailerView() else caravanView()

    private fun trailerView(): LevelView {
        val r = ble.reading.value
        val fresh = r != null && System.currentTimeMillis() - r.atMs < STALE_MS && r.sensorOk && !r.calibrating
        val msg = when {
            ble.phase.value == TrailerBle.Phase.NO_PERMISSION -> "Bluetooth permission needed: tap Allow, then accept on the phone."
            ble.phase.value == TrailerBle.Phase.BLUETOOTH_OFF -> "Turn on Bluetooth on the phone."
            r == null -> "Looking for the trailer level dongle…"
            !r.sensorOk -> "Dongle found, but its sensor isn't answering."
            r.calibrating -> "Calibrating, keep still…"
            !fresh -> "Lost the trailer level dongle, reconnecting…"
            !r.zeroed -> "Not calibrated: use the phone page to Set level first."
            else -> null
        }
        return LevelView("Trailer level", if (fresh) r!!.pitch else null, if (fresh) r!!.roll else null,
            r?.trackMm ?: 1600, r?.hitchMm ?: 3000, "Hitch", r?.zeroed ?: false, msg)
    }

    private fun caravanView(): LevelView {
        val st = app.hub.state.value
        val l = st?.lvl
        val live = app.hub.status.value.conn == Conn.CONNECTED && app.hub.age.value.live && l != null && l.online
        val msg = when {
            st == null || !app.hub.age.value.live -> "No connection to the caravan hub."
            l == null || !l.online -> "Caravan level sensor offline."
            !l.zeroed -> "Not calibrated: Set level in the app first."
            else -> null
        }
        return LevelView("Caravan level", if (live) l!!.pitch else null, if (live) l!!.roll else null,
            l?.trackMm ?: 1900, l?.jockeyMm ?: 4500, "Jockey", l?.zeroed ?: false, msg)
    }

    override fun onGetTemplate(): Template {
        val v = view()
        lastSig = v.signature() + ble.phase.value
        val pane = Pane.Builder()
        if (v.message != null) pane.addRow(Row.Builder().setTitle(v.message).build())
        pane.addRow(Row.Builder().setTitle(v.wheelLine()).apply { if (v.live) addText(v.wheelDetail()) }.build())
        pane.addRow(Row.Builder().setTitle(v.frontLine()).apply { if (v.live) addText(v.frontDetail()) }.build())
        if (carContext.carAppApiLevel >= 4) {
            pane.setImage(CarIcon.Builder(IconCompat.createWithBitmap(bubble(v))).build())
        }
        if (mode == Mode.TRAILER && ble.phase.value == TrailerBle.Phase.NO_PERMISSION) {
            pane.addAction(Action.Builder().setTitle("Allow")
                .setBackgroundColor(CarColor.GREEN)
                .setOnClickListener {
                    carContext.requestPermissions(TrailerBle.permissions()) { _, _ ->
                        ble.stop(); ble.start(); invalidate()
                    }
                }.build())
        }
        pane.addAction(Action.Builder()
            .setTitle(if (mode == Mode.TRAILER) "Caravan" else "Trailer")
            .setOnClickListener {
                mode = if (mode == Mode.TRAILER) Mode.CARAVAN else Mode.TRAILER
                if (mode == Mode.TRAILER) ble.start() else ble.stop()
                invalidate()
            }.build())
        return PaneTemplate.Builder(pane.build())
            .setTitle(v.title)
            .setHeaderAction(Action.APP_ICON)
            .build()
    }

    /** Bubble level picture, same look as the phone pages. */
    private fun bubble(v: LevelView): Bitmap {
        val s = 480
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = s / 2f
        val cy = s / 2f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.rgb(70, 76, 82) }
        c.drawColor(Color.rgb(20, 22, 24))
        for (r in listOf(220f, 150f, 75f)) c.drawCircle(cx, cy, r, ring)
        c.drawCircle(cx, cy, 36f, Paint(ring).apply { color = Color.rgb(143, 219, 58) })
        c.drawLine(cx - 230, cy, cx + 230, cy, ring)
        c.drawLine(cx, cy - 230, cx, cy + 230, ring)
        // the van/trailer seen from above, front up
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.rgb(100, 116, 139) }
        c.drawRoundRect(cx - 90, cy - 85, cx + 90, cy + 120, 14f, 14f, body)
        c.drawPath(Path().apply { moveTo(cx - 45, cy - 85); lineTo(cx, cy - 160); lineTo(cx + 45, cy - 85) }, body)
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(158, 164, 166); textSize = 26f; textAlign = Paint.Align.CENTER }
        c.drawText("FRONT", cx, 30f, label)
        if (v.live) {
            var bx = (-v.roll!! * PX_PER_DEG).toFloat()
            var by = (-v.pitch!! * PX_PER_DEG).toFloat()  // bubble floats to the high side
            val d = hypot(bx, by)
            if (d > 210f) { bx *= 210f / d; by *= 210f / d }
            val col = when {
                v.rollOk && v.pitchOk -> Color.rgb(143, 219, 58)
                abs(v.roll) < 1 && abs(v.pitch) < 1 -> Color.rgb(245, 158, 11)
                else -> Color.rgb(239, 68, 68)
            }
            c.drawCircle(cx + bx, cy + by, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
        }
        return bmp
    }

    companion object {
        private const val STALE_MS = 3000L
        private const val PX_PER_DEG = 70.0
    }
}
