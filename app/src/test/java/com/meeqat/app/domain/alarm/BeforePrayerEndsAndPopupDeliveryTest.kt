package com.meeqat.app.domain.alarm

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.meeqat.app.data.prefs.DirectBootSnapshotStore
import com.meeqat.app.data.prefs.SettingsRepository
import com.meeqat.app.domain.model.AlarmDefaults
import com.meeqat.app.domain.model.AppSettings
import com.meeqat.app.domain.model.CalculationMethodOption
import com.meeqat.app.domain.model.LocationConfig
import com.meeqat.app.domain.model.PrayerAlarmRule
import com.meeqat.app.domain.model.PrayerType
import com.meeqat.app.domain.prayer.PrayerCalculationEngine
import com.meeqat.app.domain.share.SettingsShareCodec
import com.meeqat.app.domain.share.ShareCategory
import com.meeqat.app.platform.alarm.ActiveAlarmPayload
import com.meeqat.app.platform.alarm.AlarmRingingService
import com.meeqat.app.platform.alarm.AlarmTriggerReceiver
import com.meeqat.app.platform.alarm.RepeatScheduler
import com.meeqat.app.platform.alarm.RepeatSpec
import com.meeqat.app.platform.alarm.ScheduleCoordinator
import com.meeqat.app.platform.alarm.formatWindowProgress
import com.meeqat.app.platform.notification.AthanTriggerReceiver
import com.meeqat.app.platform.notification.NotificationChannelRegistry
import com.meeqat.app.platform.wallpaper.WallpaperStyle
import com.meeqat.app.ui.ReliabilityStatus
import com.meeqat.app.ui.UpdaterUiState
import com.meeqat.app.ui.screens.SettingsScreen
import com.meeqat.app.ui.theme.MeeqatTheme
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BeforePrayerEndsAndPopupDeliveryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun reminderOffsetsAndPostMidnightIslamicMidnightSchedulingWork() {
        assertEquals(listOf(15), BeforePrayerEndsScheduler.reminderOffsets(15, 0, null))
        assertEquals(listOf(30, 25, 20, 15, 10, 5), BeforePrayerEndsScheduler.reminderOffsets(30, 5, null))
        assertEquals(listOf(20, 13, 6), BeforePrayerEndsScheduler.reminderOffsets(20, 7, null))
        assertEquals(listOf(44, 29, 14), BeforePrayerEndsScheduler.reminderOffsets(90, 15, 45))

        val nyc = LocationConfig("New York, US", 40.7128, -74.0060, "America/New_York", false, "US")
        val config = BeforePrayerEndsConfig(
            enabled = true,
            leadMinutes = 30,
            repeatEnabled = true,
            repeatIntervalMinutes = 5,
            enabledTargetsMask = BeforePrayerEndsTarget.ALL_MASK,
            playSound = true,
        )
        val settings = AppSettings(
            location = nyc,
            calculationMethod = CalculationMethodOption.NORTH_AMERICA,
            beforePrayerEnds = config,
        )
        val june20 = LocalDate.of(2026, 6, 20)
        val midnight = PrayerCalculationEngine.calculateDay(june20, settings).middleOfTheNight
        val now = midnight.minusSeconds(20 * 60L)

        val events = BeforePrayerEndsScheduler.upcomingEvents(config, settings, now, horizonDays = 2, maxEvents = 48)
        assertEquals(48, events.size)
        for (i in 1 until events.size) {
            assertTrue(!events[i].fireAt.isBefore(events[i - 1].fireAt))
        }
        val yesterdayMidnight = events.filter {
            it.target == BeforePrayerEndsTarget.MIDNIGHT && it.prayerLocalDate == june20
        }
        assertEquals(listOf(15, 10, 5), yesterdayMidnight.map { it.minutesRemaining })
    }

    @Test
    fun popupDeliveryModePostsHeadsUpNotificationInsteadOfStartingAlarmRingingService() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val settings = AppSettings(alarmDeliveryMode = AlarmDeliveryMode.POPUP_NOTIFICATION)
        val triggerMs = System.currentTimeMillis()
        val intent = ScheduleCoordinator.testAlarmIntent(app, settings, triggerMs)
        assertEquals(AlarmDeliveryMode.POPUP_NOTIFICATION.storageKey, intent.getStringExtra(AlarmTriggerReceiver.EXTRA_DELIVERY_MODE))

        // Clear any prior services/notifications
        shadowOf(app).clearStartedServices()
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()

        AlarmTriggerReceiver().onReceive(app, intent)

        // AlarmRingingService MUST NOT be started in pop-up notification mode!
        val nextService: Intent? = shadowOf(app).nextStartedService
        assertNull("Expected no AlarmRingingService in pop-up notification mode", nextService)

        val posted = shadowOf(nm).allNotifications
        assertEquals(1, posted.size)
        assertEquals(NotificationChannelRegistry.CHANNEL_POPUP_ALERT, posted.first().channelId)
    }

    @Test
    fun scheduleCoordinatorSchedulesBeforePrayerEndsRemindersWithPr17Titles() {
        val nyc = LocationConfig("New York, US", 40.7128, -74.0060, "America/New_York", false, "US")
        val settings = AppSettings(
            location = nyc,
            calculationMethod = CalculationMethodOption.NORTH_AMERICA,
            alarmsMasterEnabled = false,
            beforePrayerEnds = BeforePrayerEndsConfig(
                enabled = true,
                leadMinutes = 30,
                repeatEnabled = true,
                repeatIntervalMinutes = 5,
                enabledTargetsMask = BeforePrayerEndsTarget.ALL_MASK,
            ),
        )
        val day = LocalDate.of(2026, 6, 20)
        val times = PrayerCalculationEngine.calculateDay(day, settings)
        val now = times.dhuhr.plusSeconds(60) // afternoon before Asr (Dhuhr ends)

        val summary = ScheduleCoordinator.rescheduleWithState(app, settings, emptyList(), now = now)
        assertTrue(summary.scheduledNotificationCount >= 48)

        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val titles = shadowOf(am).scheduledAlarms.mapNotNull { alarm ->
            shadowOf(alarm.operation).savedIntent.getStringExtra("extra_title")
        }
        assertTrue("Expected 'Dhuhr ends in 30m' in $titles", titles.any { it == "Dhuhr ends in 30m" })
        assertTrue("Expected 'Dhuhr ends in 5m' in $titles", titles.any { it == "Dhuhr ends in 5m" })
        assertTrue("Expected 'Isha ends in 30m' in $titles", titles.any { it == "Isha ends in 30m" })
    }

    @Test
    fun settingsRepoDirectBootAndShareCodecPersistAndShareAlertOptions() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = scope) {
                app.cacheDir.resolve("bpe_persist_${System.nanoTime()}.preferences_pb")
            },
        )
        val bpe = BeforePrayerEndsConfig(
            enabled = true,
            leadMinutes = 25,
            repeatEnabled = true,
            repeatIntervalMinutes = 10,
            enabledTargetsMask = BeforePrayerEndsTarget.SUNRISE.bitMask or BeforePrayerEndsTarget.MIDNIGHT.bitMask,
            playSound = false,
        )
        val saved = repo.update {
            it.copy(alarmDeliveryMode = AlarmDeliveryMode.POPUP_NOTIFICATION, beforePrayerEnds = bpe)
        }
        assertEquals(AlarmDeliveryMode.POPUP_NOTIFICATION, saved.alarmDeliveryMode)
        assertEquals(bpe, saved.beforePrayerEnds)

        DirectBootSnapshotStore.save(app, saved, emptyList())
        val loadedBoot = DirectBootSnapshotStore.load(app)!!
        assertEquals(AlarmDeliveryMode.POPUP_NOTIFICATION, loadedBoot.settings.alarmDeliveryMode)
        assertEquals(bpe, loadedBoot.settings.beforePrayerEnds)

        // Share code TLV 0x11 round-trip
        val code = SettingsShareCodec.encode(
            settings = saved,
            alarmRules = listOf(PrayerAlarmRule(id = 1, prayer = PrayerType.FAJR, enabled = true)),
            alarmDefaults = AlarmDefaults(),
            wallpaperStyle = WallpaperStyle(),
            appLanguageCode = null,
            categories = setOf(ShareCategory.NOTIFICATIONS, ShareCategory.ALARMS),
        )
        val bundle = SettingsShareCodec.decode(code)
        assertEquals(AlarmDeliveryMode.POPUP_NOTIFICATION, bundle.alarmDeliveryMode)
        assertEquals(bpe, bundle.beforePrayerEnds)
    }

    @Test
    fun settingsUiConfiguresBeforePrayerEndsAndPopupDeliveryMode() {
        var latestSettings by mutableStateOf(AppSettings())

        composeRule.setContent {
            MeeqatTheme {
                SettingsScreen(
                    settings = latestSettings,
                    reliability = ReliabilityStatus(true, true, true, true, true),
                    updaterState = UpdaterUiState.Idle,
                    hasSavedToken = false,
                    focusUpdates = false,
                    onRefreshReliability = {},
                    onOpenLocation = {},
                    onSelectTheme = {},
                    onSelectLayout = {},
                    onUpdateSettings = { transform -> latestSettings = transform(latestSettings) },
                    onUpdatePrayerNotification = { _, _ -> },
                    onToggleSilentMode = {},
                    onImportCustomAudio = {},
                    onSetLanguage = {},
                    onTestAlarm5s = {},
                    onTestAthan5s = {},
                    onSaveGithubToken = {},
                    onCheckUpdatesNow = {},
                    onDownloadUpdate = {},
                    bottomPadding = 86.dp,
                )
            }
        }

        // 1. Sound & notifications -> Before prayer ends
        composeRule.onNodeWithText("Sound & notifications").performScrollTo().performClick()
        composeRule.onNodeWithText("Notify before prayer ends").performScrollTo().performClick()
        composeRule.onNodeWithText("30m").performScrollTo().performClick()
        composeRule.onNodeWithText("Repeat until prayer time").performScrollTo().performClick()
        composeRule.onNodeWithText("Sends 6 notifications at 30, 25, 20, 15, 10, 5 min before the next prayer comes in.")
            .performScrollTo().assertIsDisplayed()

        // Expand Apply to prayers and verify Sunrise (Fajr ends) & Midnight (Isha ends)
        composeRule.onNodeWithText("Apply to prayers").performScrollTo().performClick()
        composeRule.onNodeWithText("Sunrise (Fajr ends)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Midnight (Isha ends)").performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle {
            assertTrue(latestSettings.beforePrayerEnds.enabled)
            assertEquals(30, latestSettings.beforePrayerEnds.leadMinutes)
            assertTrue(latestSettings.beforePrayerEnds.repeatEnabled)
            assertEquals(5, latestSettings.beforePrayerEnds.repeatIntervalMinutes)
        }
    }

    @Test
    fun dynamicAlertProgressRecalculatesOverTimeAcrossAlarmsRepeatsPersistenceAndShareCode() = runBlocking {
        // 58-minute window: at +29m -> 50% elapsed, 29 minutes remaining; at +39m -> 67% elapsed, 19 minutes remaining
        val winStart = 1_800_000_000_000L
        val winEnd = winStart + 58 * 60_000L
        val atHalf = winStart + 29 * 60_000L
        val atLater = winStart + 39 * 60_000L

        assertEquals("50% elapsed", app.formatWindowProgress(winStart, winEnd, atHalf, AlertProgressDisplay.PERCENT_ELAPSED))
        assertEquals("29 minutes remaining", app.formatWindowProgress(winStart, winEnd, atHalf, AlertProgressDisplay.TIME_REMAINING))
        assertEquals("50% elapsed, 29 minutes remaining", app.formatWindowProgress(winStart, winEnd, atHalf, AlertProgressDisplay.BOTH))

        // ActiveAlarmPayload computes dynamic text as time advances rather than showing static "50% elapsed"
        val spec = RepeatSpec("alarm/1/$atHalf", 10, winEnd, winStart)
        val intent = Intent(app, AlarmTriggerReceiver::class.java).apply {
            ActiveAlarmPayload.attach(this, AppSettings(alertProgressDisplay = AlertProgressDisplay.BOTH), spec, customLabel = "")
            putExtra(AlarmRingingService.EXTRA_RULE_DESC, "50% elapsed")
        }
        val payload = ActiveAlarmPayload(intent, spec)
        assertEquals("50% elapsed, 29 minutes remaining", payload.dynamicStatusText(app, atHalf))
        assertEquals("67% elapsed, 19 minutes remaining", payload.dynamicStatusText(app, atLater))
        assertEquals("50% elapsed", payload.dynamicStatusText(app, winStart - 5 * 60_000L))

        val snoozedPayload = ActiveAlarmPayload(payload.snoozeIntent("Snoozed"), spec)
        assertEquals("67% elapsed, 19 minutes remaining · Snoozed", snoozedPayload.dynamicStatusText(app, atLater))

        // Repeating prayer notification follow-up displays dynamic live progress instead of static entry text
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()
        val nowMs = System.currentTimeMillis()
        val liveStart = nowMs - 39 * 60_000L
        val liveEnd = nowMs + 19 * 60_000L
        val repeatSpec = RepeatSpec("notification/dhuhr/$liveStart", 10, liveEnd, liveStart)
        val firstNotif = Intent(app, AthanTriggerReceiver::class.java).apply {
            putExtra(AthanTriggerReceiver.EXTRA_IS_REMINDER, false)
            putExtra(AthanTriggerReceiver.EXTRA_PLAY_AUDIO, false)
            putExtra(AthanTriggerReceiver.EXTRA_TITLE, "Dhuhr Time")
            putExtra(AthanTriggerReceiver.EXTRA_BODY, "Dhuhr has entered in New York (12:00 PM)")
            putExtra(AthanTriggerReceiver.EXTRA_PROGRESS_DISPLAY, AlertProgressDisplay.BOTH.storageKey)
            RepeatScheduler.attach(this, repeatSpec)
        }
        assertTrue(RepeatScheduler.onDelivery(app, firstNotif, liveStart))
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val followUpIntent = shadowOf(am).scheduledAlarms
            .map { shadowOf(it.operation).savedIntent }
            .first { RepeatScheduler.isFollowUp(it) && RepeatSpec.from(it)?.key == repeatSpec.key }
        val due = followUpIntent.getLongExtra("repeat_due", 0L)
        assertTrue(due > 0L)
        // Fire the follow-up right now (at ~67% elapsed, 19 min remaining)
        val prefs = app.createDeviceProtectedStorageContext().getSharedPreferences("active_repeats", Context.MODE_PRIVATE)
        prefs.edit().putLong(repeatSpec.key, due).apply()
        AthanTriggerReceiver().onReceive(app, followUpIntent)
        val postedBody = shadowOf(nm).allNotifications
            .firstOrNull { it.extras.getString("android.title") == "Dhuhr Time" }
            ?.extras?.getCharSequence("android.text")?.toString().orEmpty()
        assertTrue("Expected dynamic progress in repeating notification body, got: $postedBody",
            postedBody.contains("% elapsed") && postedBody.contains("remaining"))

        // Persistence (SettingsRepository + DirectBootSnapshotStore) and MQ1- share TLV 0x13
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = SettingsRepository(
            PreferenceDataStoreFactory.create(scope = scope) {
                app.cacheDir.resolve("progress_persist_${System.nanoTime()}.preferences_pb")
            },
        )
        val saved = repo.update { it.copy(alertProgressDisplay = AlertProgressDisplay.TIME_REMAINING) }
        assertEquals(AlertProgressDisplay.TIME_REMAINING, saved.alertProgressDisplay)
        DirectBootSnapshotStore.save(app, saved, emptyList())
        assertEquals(AlertProgressDisplay.TIME_REMAINING, DirectBootSnapshotStore.load(app)!!.settings.alertProgressDisplay)

        val code = SettingsShareCodec.encode(
            settings = saved,
            alarmRules = listOf(PrayerAlarmRule(id = 1, prayer = PrayerType.FAJR, enabled = true)),
            alarmDefaults = AlarmDefaults(),
            wallpaperStyle = WallpaperStyle(),
            appLanguageCode = null,
            categories = setOf(ShareCategory.ALARMS),
        )
        val bundle = SettingsShareCodec.decode(code)
        assertEquals(0, bundle.ignoredPlatformExtrasCount)
        assertEquals(AlertProgressDisplay.TIME_REMAINING, bundle.alertProgressDisplay)
    }
}
