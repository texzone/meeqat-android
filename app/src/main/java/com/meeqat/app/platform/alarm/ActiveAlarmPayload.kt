package com.meeqat.app.platform.alarm

import android.content.Context
import android.content.Intent
import com.meeqat.app.R
import com.meeqat.app.domain.alarm.AlertProgressDisplay
import com.meeqat.app.domain.model.AlarmBackground
import com.meeqat.app.domain.model.AlarmPlaybackDuration
import com.meeqat.app.domain.model.AppSettings
import com.meeqat.app.domain.model.MeeqatSound
import com.meeqat.app.domain.model.SnoozeKind
import com.meeqat.app.domain.model.SnoozeOptions
import com.meeqat.app.domain.model.TodayTheme

/** Everything needed for a ring, including before the first unlock after a reboot. */
class ActiveAlarmPayload(private val source: Intent, val occurrence: RepeatSpec) {
    val prayerKey = source.getStringExtra(AlarmRingingService.EXTRA_PRAYER_KEY) ?: "fajr"
    val prayerName = source.getStringExtra(AlarmRingingService.EXTRA_PRAYER_NAME).orEmpty()
    val ruleDesc = source.getStringExtra(AlarmRingingService.EXTRA_RULE_DESC).orEmpty()
    val customLabel = source.getStringExtra(CUSTOM_LABEL).orEmpty()
    val progressDisplay = AlertProgressDisplay.fromStorageKey(source.getStringExtra(PROGRESS_DISPLAY))
    val isSnoozed = source.getBooleanExtra(IS_SNOOZED, false)
    val windowStartMillis = occurrence.windowStartMillis
    val soundKey = source.getStringExtra(AlarmRingingService.EXTRA_SOUND_KEY) ?: MeeqatSound.FAJR_HORIZON.storageKey
    val playbackDuration = AlarmPlaybackDuration.fromStorageKey(source.getStringExtra(AlarmRingingService.EXTRA_PLAYBACK_DURATION_KEY))
    val customPath = source.getStringExtra(AlarmRingingService.EXTRA_CUSTOM_PATH)
    val vibrate = source.getBooleanExtra(AlarmRingingService.EXTRA_VIBRATE, true)
    val crescendo = source.getBooleanExtra(AlarmRingingService.EXTRA_CRESCENDO, true)
    val snoozeMinutes = source.getIntExtra(AlarmRingingService.EXTRA_SNOOZE_MIN, 5).coerceIn(1, 30)
    val repeat = occurrence.takeIf { it.minutes > 0 }
    val background = AlarmBackground.fromKey(source.getStringExtra(BACKGROUND))
    val sky = source.getStringExtra(SKY)
    val theme = TodayTheme.fromStorageKey(source.getStringExtra(THEME))
    val options = SnoozeOptions(
        source.getBooleanExtra(SUPER, false),
        source.getBooleanExtra(FINAL, false),
        source.getIntExtra(MINUTES, 15).coerceIn(SnoozeOptions.MINUTES_RANGE),
    )

    fun deadline(kind: SnoozeKind, now: Long) = options.deadline(kind, now, snoozeMinutes, occurrence.endMillis)

    fun dynamicStatusText(context: Context, nowMillis: Long): String {
        val liveProgress = context.formatWindowProgress(
            windowStartMillis = windowStartMillis,
            windowEndMillis = occurrence.endMillis,
            nowMillis = nowMillis,
            display = progressDisplay,
        )
        val snoozedText = context.getString(R.string.snoozed)
        val trimmedLabel = customLabel.trim()
        val parts = mutableListOf<String>()
        if (liveProgress != null) {
            if (trimmedLabel.isNotEmpty()) parts.add(trimmedLabel)
            parts.add(liveProgress)
            if (isSnoozed) parts.add(snoozedText)
        } else if (ruleDesc.isNotBlank()) {
            parts.add(ruleDesc)
            if (isSnoozed && !ruleDesc.endsWith(snoozedText)) parts.add(snoozedText)
        }
        return parts.joinToString(" · ")
    }

    fun repeatIntent(): Intent = Intent().putExtras(source)

    fun snoozeIntent(suffix: String): Intent = Intent().putExtras(source).apply {
        putExtra(IS_SNOOZED, true)
        if (!ruleDesc.endsWith(suffix)) putExtra(AlarmRingingService.EXTRA_RULE_DESC, "$ruleDesc · $suffix")
    }

    companion object {
        private const val BACKGROUND = "alarm_background"
        private const val SKY = "alarm_sky"
        private const val THEME = "alarm_theme"
        private const val SUPER = "super_snooze"
        private const val FINAL = "final_snooze"
        private const val MINUTES = "final_minutes"
        private const val CUSTOM_LABEL = "alarm_custom_label"
        private const val PROGRESS_DISPLAY = "alarm_progress_display"
        private const val IS_SNOOZED = "alarm_is_snoozed"

        fun attach(intent: Intent, settings: AppSettings, occurrence: RepeatSpec, customLabel: String = "") {
            occurrence.putInto(intent)
            intent.putExtra(BACKGROUND, settings.alarmBackground.name)
            intent.putExtra(SKY, settings.alarmSky)
            intent.putExtra(THEME, settings.todayTheme.storageKey)
            intent.putExtra(SUPER, settings.snoozeOptions.superEnabled)
            intent.putExtra(FINAL, settings.snoozeOptions.finalEnabled)
            intent.putExtra(MINUTES, settings.snoozeOptions.minutesBeforeEnd)
            intent.putExtra(CUSTOM_LABEL, customLabel)
            intent.putExtra(PROGRESS_DISPLAY, settings.alertProgressDisplay.storageKey)
        }
    }
}
