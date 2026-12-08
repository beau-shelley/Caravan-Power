package com.trailerlevel.app.car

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
import com.trailerlevel.app.LevelBle
import com.trailerlevel.app.LevelView
import com.trailerlevel.app.TrailerLevelApp
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The car screen: bubble picture plus "Left wheel: up 22 mm" / "Hitch: down
 * 26 mm". Android Auto only allows its own templates, so the bubble is a
 * picture refreshed about twice a second (only when what it shows changes).
 */
class LevelCarScreen(car: CarContext) : Screen(car) {
    private val ble = TrailerLevelApp.instance.ble
    private var lastSig = ""
    private val tick = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            if (signature() != lastSig) invalidate()  // same template type: a refresh, not a new step
            tick.postDelayed(this, 500)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { ble.acquire(); tick.post(refresh) }
            override fun onStop(owner: LifecycleOwner) { tick.removeCallbacks(refresh); ble.release() }
        })
    }

    private fun view() = LevelView.of(ble.reading.value, ble.phase.value, ble.displayName(ble.current.value))
    private fun signature() = view().signature() + ble.phase.value + ble.current.value + ble.nearby.value.size +
        ((ble.linkRssi.value ?: 0) < -88) +
        view().roll?.let { (it * 10).toInt() } + "/" + view().pitch?.let { (it * 10).toInt() }

    override fun onGetTemplate(): Template {
        val v = view()
        lastSig = signature()
        val pane = Pane.Builder()
        v.message?.let { pane.addRow(Row.Builder().setTitle(it).build()) }
        pane.addRow(Row.Builder().setTitle(v.wheelLine()).apply { if (v.live) addText(v.wheelDetail()) }.build())
        pane.addRow(Row.Builder().setTitle(v.hitchLine()).apply { if (v.live) addText(v.hitchDetail()) }.build())
        ble.linkRssi.value?.takeIf { it < -88 }?.let {
            pane.addRow(Row.Builder().setTitle("Weak Bluetooth signal ($it dBm)").build())
        }
        if (carContext.carAppApiLevel >= 4) pane.setImage(CarIcon.Builder(IconCompat.createWithBitmap(bubble(v))).build())

        if (ble.phase.value == LevelBle.Phase.NO_PERMISSION) {
            pane.addAction(Action.Builder().setTitle("Allow Bluetooth").setBackgroundColor(CarColor.GREEN)
                .setOnClickListener { carContext.requestPermissions(LevelBle.permissions()) { _, _ -> ble.restart(); invalidate() } }
                .build())
        }
        // Several sensors in range (e.g. two trailers): step to the next one.
        val nearby = ble.nearby.value.map { it.address }
        val others = (nearby + listOfNotNull(ble.current.value)).distinct()
        if (others.size > 1) {
            pane.addAction(Action.Builder().setTitle("Next sensor").setOnClickListener {
                val i = others.indexOf(ble.current.value)
                ble.choose(others[(i + 1) % others.size])
                invalidate()
            }.build())
        }
        val title = ble.displayName(ble.current.value)?.let { "Level · $it" } ?: "Trailer Level"
        return PaneTemplate.Builder(pane.build()).setTitle(title).setHeaderAction(Action.APP_ICON).build()
    }

    private fun bubble(v: LevelView): Bitmap {
        val s = 480
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = s / 2f
        val cy = s / 2f
        c.drawColor(Color.rgb(20, 22, 24))
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.rgb(70, 76, 82) }
        for (r in listOf(220f, 147f, 73f)) c.drawCircle(cx, cy, r, ring)
        c.drawCircle(cx, cy, 36f, Paint(ring).apply { color = Color.rgb(143, 219, 58) })
        c.drawLine(cx - 230, cy, cx + 230, cy, ring)
        c.drawLine(cx, cy - 230, cx, cy + 230, ring)
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.rgb(100, 116, 139) }
        c.drawRoundRect(cx - 85, cy - 75, cx + 85, cy + 125, 14f, 14f, body)
        c.drawPath(Path().apply { moveTo(cx - 42, cy - 75); lineTo(cx, cy - 150); lineTo(cx + 42, cy - 75) }, body)
        c.drawText("FRONT", cx, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(158, 164, 166); textSize = 26f; textAlign = Paint.Align.CENTER })
        if (v.live) {
            var bx = (-v.roll!! * PX_PER_DEG).toFloat()
            var by = (-v.pitch!! * PX_PER_DEG).toFloat()  // bubble floats to the high side
            val d = hypot(bx, by)
            if (d > 205f) { bx *= 205f / d; by *= 205f / d }
            val col = when {
                v.rollOk && v.pitchOk -> Color.rgb(143, 219, 58)
                abs(v.roll) < 1 && abs(v.pitch) < 1 -> Color.rgb(245, 158, 11)
                else -> Color.rgb(239, 68, 68)
            }
            c.drawCircle(cx + bx, cy + by, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
        }
        return bmp
    }

    companion object { private const val PX_PER_DEG = 73.0 }  // 3 degrees at the outer ring
}
