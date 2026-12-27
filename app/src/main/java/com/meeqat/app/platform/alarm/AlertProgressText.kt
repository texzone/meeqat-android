package com.meeqat.app.platform.alarm

import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import com.meeqat.app.R
import com.meeqat.app.domain.alarm.AlertProgressDisplay
import com.meeqat.app.domain.alarm.PrayerWindowProgress

internal fun Context.formatAlertDuration(minutes: Int): String {
    val clamped = minutes.coerceAtLeast(0)
    val locale = resources.configuration.locales[0]
    val format = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.WIDE)
    val measures = buildList {
        if (clamped >= 60) add(Measure(clamped / 60, MeasureUnit.HOUR))
        if (clamped % 60 != 0 || clamped == 0) add(Measure(clamped % 60, MeasureUnit.MINUTE))
    }
    return format.formatMeasures(*measures.toTypedArray())
}

internal fun Context.formatAlertProgress(
    progress: PrayerWindowProgress,
    display: AlertProgressDisplay,
): String {
    val percentText = getString(R.string.elapsed, progress.percentElapsed)
    val remainingText = getString(R.string.alert_progress_remaining, formatAlertDuration(progress.remainingMinutes))
    return when (display) {
        AlertProgressDisplay.PERCENT_ELAPSED -> percentText
        AlertProgressDisplay.TIME_REMAINING -> remainingText
        AlertProgressDisplay.BOTH -> getString(R.string.alert_progress_both, percentText, remainingText)
    }
}

internal fun Context.formatWindowProgress(
    windowStartMillis: Long,
    windowEndMillis: Long,
    nowMillis: Long,
    display: AlertProgressDisplay,
): String? {
    val progress = PrayerWindowProgress.compute(windowStartMillis, windowEndMillis, nowMillis) ?: return null
    return formatAlertProgress(progress, display)
}
