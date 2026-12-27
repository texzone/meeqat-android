package com.meeqat.app.domain.alarm

import androidx.annotation.StringRes
import com.meeqat.app.R
import kotlin.math.roundToInt

/**
 * Controls how live prayer-window progress is shown in alarms and repeating notifications.
 */
enum class AlertProgressDisplay(
    val storageKey: String,
    @StringRes val labelRes: Int,
    @StringRes val exampleRes: Int,
) {
    PERCENT_ELAPSED(
        "percent_elapsed",
        R.string.alert_progress_percent,
        R.string.alert_progress_percent_example,
    ),
    TIME_REMAINING(
        "time_remaining",
        R.string.alert_progress_remaining_option,
        R.string.alert_progress_remaining_example,
    ),
    BOTH(
        "both",
        R.string.alert_progress_both_option,
        R.string.alert_progress_both_example,
    );

    companion object {
        fun fromStorageKey(key: String?): AlertProgressDisplay =
            entries.firstOrNull { it.storageKey == key } ?: BOTH
    }
}

/**
 * Live prayer-window progress computed dynamically at a specific instant.
 */
data class PrayerWindowProgress(
    val percentElapsed: Int,
    val remainingMinutes: Int,
) {
    companion object {
        fun compute(
            windowStartMillis: Long,
            windowEndMillis: Long,
            nowMillis: Long,
        ): PrayerWindowProgress? {
            if (windowStartMillis <= 0L ||
                windowEndMillis <= windowStartMillis ||
                windowEndMillis == Long.MAX_VALUE ||
                nowMillis < windowStartMillis
            ) {
                return null
            }
            val total = windowEndMillis - windowStartMillis
            val elapsed = (nowMillis - windowStartMillis).coerceIn(0L, total)
            val remainingMs = (windowEndMillis - nowMillis).coerceAtLeast(0L)
            val pct = ((elapsed.toDouble() / total.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
            val remMins = if (remainingMs == 0L) 0 else ((remainingMs + 59_999L) / 60_000L).toInt()
            return PrayerWindowProgress(percentElapsed = pct, remainingMinutes = remMins)
        }
    }
}
