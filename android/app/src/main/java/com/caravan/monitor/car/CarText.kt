package com.caravan.monitor.car

import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.model.CarColor
import androidx.car.app.model.ForegroundCarColorSpan
import com.caravan.monitor.WidgetColors

/** Text in one of the car's own colours (the car keeps them readable in day and night mode). */
internal fun carColored(s: String, argb: Long): CharSequence {
    val c = when (argb) {
        WidgetColors.LIME -> CarColor.GREEN
        WidgetColors.ALARM, WidgetColors.CRIT -> CarColor.RED
        WidgetColors.WARN, WidgetColors.GAS -> CarColor.YELLOW
        WidgetColors.WATER -> CarColor.BLUE
        else -> return s
    }
    return SpannableString(s).apply { setSpan(ForegroundCarColorSpan.create(c), 0, s.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE) }
}
