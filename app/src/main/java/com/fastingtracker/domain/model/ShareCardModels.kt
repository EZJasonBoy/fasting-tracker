package com.fastingtracker.domain.model

import com.fastingtracker.domain.usecase.statistics.FastingProgress
import com.fastingtracker.domain.util.DailyFastingDistributor
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

enum class ShareCardTheme {
    WARM_PAPER,
    DEEP_CHARCOAL
}

enum class ShareCardAspectRatio(
    val logicalWidthDp: Int,
    val logicalHeightDp: Int,
    val shortLabel: String
) {
    CARD_3X4(360, 480, "3:4"),
    STORY_9X16(360, 640, "9:16")
}

data class ShareCardOptions(
    val theme: ShareCardTheme = ShareCardTheme.WARM_PAPER,
    val aspectRatio: ShareCardAspectRatio = ShareCardAspectRatio.CARD_3X4,
    val showTimeInfo: Boolean = true,
    val showStreak: Boolean = true,
    val showMoodAndNotes: Boolean = false
)

data class WeeklyShareDay(
    val date: LocalDate,
    val totalHours: Double
)

sealed interface ShareCardPayload {
    val streakCount: Int
    val supportsStreakToggle: Boolean get() = streakCount > 0
    val supportsMoodAndNotesToggle: Boolean get() = false

    fun effectiveOptions(raw: ShareCardOptions): ShareCardOptions = raw.copy(
        showStreak = raw.showStreak && supportsStreakToggle,
        showMoodAndNotes = raw.showMoodAndNotes && supportsMoodAndNotesToggle
    )

    data class InProgress(
        val planName: String,
        val planFastingHours: Int,
        val startTime: Instant,
        val targetEndTime: Instant,
        val capturedAt: Instant,
        val elapsedSeconds: Long,
        val targetSeconds: Long,
        val progressFraction: Float,
        val progressPercent: Int,
        val isGoalReached: Boolean,
        val overtimeSeconds: Long,
        val subPhase: FastingSubPhase,
        override val streakCount: Int
    ) : ShareCardPayload

    data class Completed(
        val planName: String,
        val startTime: Instant,
        val endTime: Instant,
        val durationSeconds: Long,
        val goalReached: Boolean,
        val highestPhase: FastingSubPhase,
        override val streakCount: Int,
        val mood: Int?,
        val notes: String?
    ) : ShareCardPayload {
        private val normalizedNotes: String? = notes?.trim()?.takeIf { it.isNotEmpty() }
        val displayNotes: String? get() = normalizedNotes
        override val supportsMoodAndNotesToggle: Boolean
            get() = mood != null || normalizedNotes != null
    }

    data class Weekly(
        val days: List<WeeklyShareDay>,
        val yAxisCeiling: Double,
        val totalHours: Double,
        val goalDaysCount: Int,
        val averageHours: Double,
        val longestHours: Double,
        override val streakCount: Int
    ) : ShareCardPayload {
        val startDate: LocalDate? get() = days.firstOrNull()?.date
        val endDate: LocalDate? get() = days.lastOrNull()?.date
    }

    data class MonthlyHeatmap(
        val month: YearMonth,
        val dailyHours: Map<LocalDate, Double>,
        val completedCount: Int,
        val totalHours: Double,
        val averageHours: Double,
        val longestHours: Double,
        override val streakCount: Int
    ) : ShareCardPayload
}

object ShareCardBuilder {

    fun inProgress(
        progress: FastingProgress,
        plan: Plan?,
        currentStreak: Int,
        capturedAt: Instant = Instant.now()
    ): ShareCardPayload.InProgress {
        val planHours = (plan?.fastingHours ?: progress.fastingHours).coerceAtLeast(1)
        val targetSeconds = max(3600L, progress.targetMinutes * 60L)
        val elapsedSeconds = max(0L, progress.elapsedTimeSeconds)
        val isGoalReached = elapsedSeconds >= targetSeconds
        val overtimeSeconds = max(0L, elapsedSeconds - targetSeconds)
        val rawFraction = elapsedSeconds.toFloat() / targetSeconds.toFloat()
        val clampedFraction = rawFraction.coerceIn(0f, 1f)
        val percent = (clampedFraction * 100f).roundToInt().coerceIn(0, 100)

        return ShareCardPayload.InProgress(
            planName = plan?.name ?: "16:8",
            planFastingHours = planHours,
            startTime = progress.startTime,
            targetEndTime = progress.expectedEndTime,
            capturedAt = capturedAt,
            elapsedSeconds = elapsedSeconds,
            targetSeconds = targetSeconds,
            progressFraction = clampedFraction,
            progressPercent = percent,
            isGoalReached = isGoalReached,
            overtimeSeconds = overtimeSeconds,
            subPhase = phaseForElapsedSeconds(elapsedSeconds),
            streakCount = max(0, currentStreak)
        )
    }

    fun completed(
        session: FastingSession,
        plan: Plan?,
        currentStreak: Int
    ): ShareCardPayload.Completed? {
        val endTime = session.endTime ?: return null
        val durationSeconds = Duration.between(session.startTime, endTime).seconds.coerceAtLeast(0L)
        val targetHours = (plan?.fastingHours ?: 16).coerceAtLeast(1)
        return ShareCardPayload.Completed(
            planName = plan?.name ?: "16:8",
            startTime = session.startTime,
            endTime = endTime,
            durationSeconds = durationSeconds,
            goalReached = durationSeconds >= targetHours * 3600L,
            highestPhase = phaseForElapsedSeconds(durationSeconds),
            streakCount = max(0, currentStreak),
            mood = session.mood,
            notes = session.notes
        )
    }

    fun weekly(
        sessions: List<FastingSession>,
        currentStreak: Int,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): ShareCardPayload.Weekly? {
        val last7Days = (6 downTo 0).map { today.minusDays(it.toLong()) }
        val dailyMap = DailyFastingDistributor.hoursByDay(sessions, zone)
        val points = last7Days.map { date ->
            WeeklyShareDay(date = date, totalHours = dailyMap[date] ?: 0.0)
        }
        val recorded = points.filter { it.totalHours > 0.0 }
        if (recorded.isEmpty()) return null

        val totalHours = recorded.sumOf { it.totalHours }
        val goalDays = points.count { it.totalHours >= 16.0 }
        val averageHours = totalHours / recorded.size
        val longestHours = recorded.maxOf { it.totalHours }
        val yAxisCeiling = max(ceil(longestHours), 24.0)

        return ShareCardPayload.Weekly(
            days = points,
            yAxisCeiling = yAxisCeiling,
            totalHours = totalHours,
            goalDaysCount = goalDays,
            averageHours = averageHours,
            longestHours = longestHours,
            streakCount = max(0, currentStreak)
        )
    }

    fun monthlyHeatmap(
        sessions: List<FastingSession>,
        displayedMonth: YearMonth,
        currentStreak: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): ShareCardPayload.MonthlyHeatmap? {
        val monthSessions = DailyFastingDistributor.sessionsIntersectingMonth(sessions, displayedMonth, zone)
        if (monthSessions.isEmpty()) return null

        val durations = monthSessions.map { s ->
            Duration.between(s.startTime, s.endTime!!).toMinutes().coerceAtLeast(0L) / 60.0
        }
        val dailyHours = DailyFastingDistributor.hoursForMonth(sessions, displayedMonth, zone)
        val totalHours = dailyHours.values.sum()
        val averageHours = durations.sum() / durations.size
        val longestHours = durations.maxOrNull() ?: 0.0

        return ShareCardPayload.MonthlyHeatmap(
            month = displayedMonth,
            dailyHours = dailyHours,
            completedCount = durations.size,
            totalHours = totalHours,
            averageHours = averageHours,
            longestHours = longestHours,
            streakCount = max(0, currentStreak)
        )
    }

    fun phaseForElapsedSeconds(elapsedSeconds: Long): FastingSubPhase {
        val hours = elapsedSeconds / 3600.0
        return when {
            hours < 12.0 -> FastingSubPhase.FASTING
            hours < 16.0 -> FastingSubPhase.FAT_BURNING
            hours < 18.0 -> FastingSubPhase.KETOSIS
            hours < 24.0 -> FastingSubPhase.DEEP_KETOSIS
            hours < 48.0 -> FastingSubPhase.AUTOPHAGY
            hours < 72.0 -> FastingSubPhase.EXTENDED_FASTING
            else -> FastingSubPhase.DEEP_AUTOPHAGY
        }
    }
}
