package com.caravan.monitor.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ForegroundCarColorSpan
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.caravan.monitor.CaravanApp
import com.caravan.monitor.CarModel
import com.caravan.monitor.HubState
import com.caravan.monitor.NetAverage
import com.caravan.monitor.WidgetColors
import com.caravan.monitor.WidgetModel
import com.caravan.monitor.WidgetRing
import com.caravan.monitor.WidgetView

/**
 * The car screen: the home-screen widget's vitals as four rows plus the battery ring.
 * Holds the app's hub connection while it's on the car screen (like the app being open)
 * and lets go when it isn't. Checks every 2 s and only redraws when something changed.
 * Anything not live shows "--", exactly as the widget does.
 */
class VitalsCarScreen(car: CarContext) : Screen(car) {
    private val app = CaravanApp.instance
    private val hub = app.hub
    private val netAvg = NetAverage()
    private var lastState: HubState? = null
    private var view: WidgetView? = null
    private var lastSig = ""
    private val tick = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            try {
                val v = build()
                view = v
                if (CarModel.signature(v) != lastSig) invalidate()  // same template: a refresh, not a new step
            } catch (_: Exception) {}
            tick.postDelayed(this, 2_000)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { hub.acquire(screen = true); tick.post(refresh) }
            override fun onStop(owner: LifecycleOwner) { tick.removeCallbacks(refresh); hub.release(screen = true); netAvg.clear() }
        })
    }

    private fun build(): WidgetView {
        val now = System.currentTimeMillis()
        val st = hub.state.value
        val age = hub.age.value
        // Net current averaged over the last minute, as on the widget (each new state once).
        if (st == null || !age.live || !st.bat.on || !st.bat.shuntOk) netAvg.clear()
        else if (st !== lastState) netAvg.add(st.bat.a, now)
        lastState = st
        return WidgetModel.build(st, hub.meta.value, age, app.usage.outlook.value, hub.status.value, now, view, netAvg.value())
    }

    override fun onGetTemplate(): Template {
        val v = view ?: try { build().also { view = it } } catch (_: Exception) { WidgetView() }
        lastSig = CarModel.signature(v)
        val pane = Pane.Builder()
        for (r in CarModel.rows(v)) {
            val row = Row.Builder().setTitle(r.title)
            if (r.text.isNotEmpty()) row.addText(colored(r.text, r.color))
            pane.addRow(row.build())
        }
        if (carContext.carAppApiLevel >= 4) {
            pane.setImage(CarIcon.Builder(IconCompat.createWithBitmap(ring(v))).build())
        }
        return PaneTemplate.Builder(pane.build()).setTitle("Caravan").setHeaderAction(Action.APP_ICON).build()
    }

    /** Text in one of the car's own colours (the car keeps them readable in day and night mode). */
    private fun colored(s: String, argb: Long): CharSequence {
        val c = when (argb) {
            WidgetColors.LIME -> CarColor.GREEN
            WidgetColors.ALARM, WidgetColors.CRIT -> CarColor.RED
            WidgetColors.WARN, WidgetColors.GAS -> CarColor.YELLOW
            WidgetColors.WATER -> CarColor.BLUE
            else -> return s
        }
        return SpannableString(s).apply { setSpan(ForegroundCarColorSpan.create(c), 0, s.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE) }
    }

    /** The widget's battery ring with the % in the middle ("--" when not live). */
    private fun ring(v: WidgetView): Bitmap {
        val px = 360
        val bmp = WidgetRing.bitmapPx(px, true, v.socPct, v.socColor, v.live, v.netFrac, v.netColor)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; textSize = px * 0.2f
            color = (if (v.live) v.socColor else WidgetColors.MUTED).toInt()
        }
        c.drawText(v.soc, px / 2f, px / 2f + p.textSize * 0.2f, p)
        if (v.net != "--") {
            p.typeface = Typeface.DEFAULT; p.textSize = px * 0.085f; p.color = v.netColor.toInt()
            c.drawText(v.net, px / 2f, px / 2f + px * 0.17f, p)
        }
        return bmp
    }
}
