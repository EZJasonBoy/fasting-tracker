package com.fastingtracker.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.fastingtracker.domain.repository.FastingSessionRepository
import com.fastingtracker.domain.repository.SettingsRepository
import com.fastingtracker.domain.usecase.statistics.GetCurrentFastingProgressUseCase
import com.fastingtracker.widget.FastingWidgetUpdater
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

/**
 * Handles goal-completion, metabolic-milestone, and eating-window transition alarms.
 * Verifies current session state, respects user notification toggles,
 * updates the ongoing Live Update notification, and refreshes Glance widgets.
 */
@AndroidEntryPoint
class FastingAlarmReceiver : BroadcastReceiver() {

    @Inject lateinit var notificationHelper: NotificationHelper
    @Inject lateinit var getCurrentFastingProgress: GetCurrentFastingProgressUseCase
    @Inject lateinit var sessionRepository: FastingSessionRepository
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var widgetUpdater: FastingWidgetUpdater

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == ACTION_EATING_WINDOW_REMINDER) {
                    // Re-verify still idle, reminder enabled, and latest completed endTime matches (±1s).
                    if (getCurrentFastingProgress() != null) return@launch
                    if (!settingsRepository.isEatingWindowReminderEnabled()) return@launch

                    val expectedLastEnded = intent.getLongExtra(EXTRA_LAST_ENDED_MILLIS, -1L)
                    val latestCompletedEnd = sessionRepository.getAllSessions()
                        .mapNotNull { it.endTime }
                        .maxOrNull()
                        ?.toEpochMilli()
                    if (expectedLastEnded <= 0L || latestCompletedEnd == null ||
                        abs(latestCompletedEnd - expectedLastEnded) > 1_000L
                    ) {
                        return@launch
                    }

                    val planName = intent.getStringExtra(EXTRA_PLAN_NAME) ?: return@launch
                    val windowEndMillis = intent.getLongExtra(EXTRA_WINDOW_END_MILLIS, -1L)
                    if (windowEndMillis <= 0L) return@launch
                    val leadMinutes = intent.getIntExtra(EXTRA_LEAD_MINUTES, 30)

                    notificationHelper.showEatingWindowReminderNotification(
                        planName = planName,
                        windowEndMillis = windowEndMillis,
                        leadMinutes = leadMinutes
                    )
                    widgetUpdater.updateAll()
                    return@launch
                }

                val progress = getCurrentFastingProgress() ?: return@launch
                val expectedSessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
                if (expectedSessionId > 0L && progress.sessionId != expectedSessionId) {
                    return@launch
                }

                when (intent.action) {
                    ACTION_MILESTONE -> {
                        val hours = intent.getIntExtra(EXTRA_MILESTONE_HOURS, 0)
                        FastingMilestone.fromHours(hours)?.let { milestone ->
                            notificationHelper.showMilestoneNotification(milestone)
                        }
                    }
                    else -> {
                        val durationHours = intent.getIntExtra(EXTRA_FASTING_HOURS, progress.fastingHours)
                        notificationHelper.showFastingCompletedNotification(durationHours)
                    }
                }

                // Refresh Live Update pill/card and Glance home widgets
                notificationHelper.showOngoingLiveUpdate(progress)
                widgetUpdater.updateAll()
            } catch (e: Exception) {
                Log.w(TAG, "Failed handling fasting alarm", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "FastingAlarmReceiver"
        const val ACTION_GOAL_COMPLETE = "com.fastingtracker.ALARM_GOAL_COMPLETE"
        const val ACTION_MILESTONE = "com.fastingtracker.ALARM_MILESTONE"
        const val ACTION_EATING_WINDOW_REMINDER = "com.fastingtracker.ALARM_EATING_WINDOW_REMINDER"
        const val EXTRA_SESSION_ID = "EXTRA_SESSION_ID"
        const val EXTRA_FASTING_HOURS = "EXTRA_FASTING_HOURS"
        const val EXTRA_MILESTONE_HOURS = "EXTRA_MILESTONE_HOURS"
        const val EXTRA_WINDOW_END_MILLIS = "EXTRA_WINDOW_END_MILLIS"
        const val EXTRA_LAST_ENDED_MILLIS = "EXTRA_LAST_ENDED_MILLIS"
        const val EXTRA_PLAN_NAME = "EXTRA_PLAN_NAME"
        const val EXTRA_LEAD_MINUTES = "EXTRA_LEAD_MINUTES"
    }
}
