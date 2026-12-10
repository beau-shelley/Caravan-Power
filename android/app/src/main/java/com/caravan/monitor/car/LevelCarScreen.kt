package com.caravan.monitor.car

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
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.caravan.monitor.CarLevel
import com.caravan.monitor.CaravanApp
import com.caravan.monitor.LevelData
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The caravan's level on the car screen (hub tilt sensor), same advice as the app's
 * Level page, plus the bubble picture. Opened with "Level" on the vitals screen; Back returns.
 * Nothing is shown unless the hub's data is live.
 */
class LevelCarScreen(car: CarContext) : Screen(car) {
    private val hub = CaravanApp.instance.hub
    private var lastSig = ""
    private val tick = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            try { if (sig() != lastSig) invalidate() } catch (_: Exception) {}
            tick.postDelayed(this, 1_000)
        }
    }

    init {
        // Held from when it's opened (before the vitals screen underneath lets go) until it's closed.
        hub.acquire(screen = true)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { tick.post(refresh) }
            override fun onStop(owner: LifecycleOwner) { tick.removeCallbacks(refresh) }
            override fun onDestroy(owner: LifecycleOwner) { hub.release(screen = true) }
        })
    }

    private fun level(): LevelData = hub.state.value?.lvl ?: LevelData()
    private fun live() = hub.age.value.live && hub.state.value != null
    private fun sig() = CarLevel.signature(level(), live())

    override fun onGetTemplate(): Template {
        val l = level()
        val live = live()
        lastSig = CarLevel.signature(l, live)
        val pane = Pane.Builder()
        for (r in CarLevel.rows(l, live)) {
            val row = Row.Builder().setTitle(r.title)
            if (r.text.isNotEmpty()) row.addText(carColored(r.text, r.color))
            pane.addRow(row.build())
        }
        if (carContext.carAppApiLevel >= 4) {
            pane.setImage(CarIcon.Builder(IconCompat.createWithBitmap(bubble(l, live && l.online))).build())
        }
        return PaneTemplate.Builder(pane.build()).setTitle(CarLevel.title(l, live)).setHeaderAction(Action.BACK).build()
    }

    /** Top view of the van (hitch at the top); the bubble floats to the HIGH side. Rings at 1, 2, 3°. */
    private fun bubble(l: LevelData, show: Boolean): Bitmap {
        val s = 400
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = s / 2f
        val cy = s / 2f
        val r = s / 2f * 0.95f
        val muted = Color.rgb(90, 96, 102)
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = muted }
        val vw = r * 0.62f
        val vh = r * 0.95f
        val top = cy - vh / 2 + r * 0.08f
        c.drawRoundRect(cx - vw / 2, top, cx + vw / 2, top + vh, r * 0.08f, r * 0.08f, body)
        c.drawPath(Path().apply { moveTo(cx - vw * 0.32f, top); lineTo(cx, cy - r * 0.78f); lineTo(cx + vw * 0.32f, top) }, body)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = muted }
        for (k in 1..3) c.drawCircle(cx, cy, r * k / 3f, if (k == 1) Paint(ring).apply { color = Color.rgb(155, 224, 58) } else ring)
        c.drawLine(cx - r, cy, cx + r, cy, ring)
        c.drawLine(cx, cy - r, cx, cy + r, ring)
        if (show) {
            val pxPerDeg = r / 3f
            var bx = (-l.roll * pxPerDeg).toFloat()
            var by = (-l.pitch * pxPerDeg).toFloat()
            val d = hypot(bx, by)
            if (d > r) { bx *= r / d; by *= r / d }
            val col = when {
                l.rollOk && l.pitchOk -> Color.rgb(155, 224, 58)
                abs(l.roll) < 1 && abs(l.pitch) < 1 -> Color.rgb(255, 176, 32)
                else -> Color.rgb(255, 107, 107)
            }
            c.drawCircle(cx + bx, cy + by, r * 0.13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
        }
        return bmp
    }
}
