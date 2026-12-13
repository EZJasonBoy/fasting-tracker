package com.fastingtracker.presentation.home

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fastingtracker.BuildConfig
import com.fastingtracker.R
import com.fastingtracker.domain.coordinator.FastingSessionCoordinator
import com.fastingtracker.domain.model.Plan
import com.fastingtracker.domain.model.PlanType
import com.fastingtracker.domain.repository.FastingSessionRepository
import com.fastingtracker.domain.repository.PlanRepository
import com.fastingtracker.domain.repository.SettingsRepository
import com.fastingtracker.domain.usecase.fasting.EndFastOutcome
import com.fastingtracker.domain.usecase.plan.CreatePlanUseCase
import com.fastingtracker.domain.usecase.plan.DeletePlanUseCase
import com.fastingtracker.domain.usecase.statistics.GetCurrentFastingProgressUseCase
import com.fastingtracker.domain.usecase.statistics.getPhaseMilestone
import com.fastingtracker.domain.util.ReviewPromptPolicy
import com.fastingtracker.domain.util.StreakCalculator
import com.fastingtracker.review.ReviewPromptManager
import com.fastingtracker.util.TickerProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val coordinator: FastingSessionCoordinator,
    private val sessionRepository: FastingSessionRepository,
    private val planRepository: PlanRepository,
    private val settingsRepository: SettingsRepository,
    private val getCurrentFastingProgress: GetCurrentFastingProgressUseCase,
    private val createPlanUseCase: CreatePlanUseCase,
    private val deletePlanUseCase: DeletePlanUseCase,
    private val reviewPromptManager: ReviewPromptManager,
    tickerProvider: TickerProvider
) : ViewModel() {

    private val _effects = Channel<HomeEffect>(Channel.BUFFERED)
    val effects: Flow<HomeEffect> = _effects.receiveAsFlow()

    val uiState: StateFlow<HomeUiState> = combine(
        sessionRepository.observeActiveSession(),
        planRepository.observeAllPlans(),
        sessionRepository.observeAllSessions(),
        settingsRepository.observeSelectedPlanId(),
        tickerProvider.ticker(1000L).onStart { emit(Unit) }
    ) { activeSession, plans, allSessions, savedPlanId, _ ->
        val now = Instant.now()
        val completedSessions = allSessions.filter { it.endTime != null }
        val streak = StreakCalculator.calculate(allSessions)
        val defaultPlan = plans.firstOrNull { it.id == savedPlanId }
            ?: plans.firstOrNull { it.fastingHours == 16 && it.eatingHours == 8 }
            ?: plans.firstOrNull()

        if (activeSession != null) {
            val activePlan = plans.firstOrNull { it.id == activeSession.planId } ?: defaultPlan
            if (activePlan != null) {
                val progress = getCurrentFastingProgress.calculate(activeSession, activePlan, now)
                HomeUiState.ActiveFasting(
                    progress = progress,
                    selectedPlan = activePlan,
                    plans = plans,
                    currentStreak = streak
                )
            } else {
                HomeUiState.Idle(
                    selectedPlan = defaultPlan,
                    plans = plans,
                    lastEndedTime = null,
                    eatingElapsedSeconds = 0L,
                    eatingTargetSeconds = null,
                    currentStreak = streak
                )
            }
        } else {
            val lastCompleted = completedSessions.maxByOrNull { it.endTime!! }
            val lastEnded = lastCompleted?.endTime
            val eatingElapsed = if (lastEnded != null) {
                Duration.between(lastEnded, now).seconds.coerceAtLeast(0L)
            } else 0L
            val eatingTarget = defaultPlan?.eatingHours?.let { it * 3600L }

            HomeUiState.Idle(
                selectedPlan = defaultPlan,
                plans = plans,
                lastEndedTime = lastEnded,
                eatingElapsedSeconds = eatingElapsed,
                eatingTargetSeconds = eatingTarget,
                currentStreak = streak
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = HomeUiState.Loading
    )

    fun onStartFasting(planId: Long, startOffsetMinutes: Long = 0L) {
        viewModelScope.launch {
            val result = coordinator.startFast(planId = planId, startOffsetMinutes = startOffsetMinutes)
            result.onFailure { e ->
                _effects.send(HomeEffect.ShowError(e.message ?: "Failed to start fast"))
            }
        }
    }

    fun onStartFastingAt(planId: Long, startTime: Instant) {
        val offsetMins = Duration.between(startTime, Instant.now()).toMinutes().coerceAtLeast(0L)
        onStartFasting(planId = planId, startOffsetMinutes = offsetMins)
    }

    fun onUpdateActiveStartTime(newStartTime: Instant) {
        viewModelScope.launch {
            coordinator.updateActiveStartTime(newStartTime).onFailure { e ->
                _effects.send(HomeEffect.ShowError(e.message ?: "Invalid start time"))
            }
        }
    }

    fun onEndFasting(
        endTime: Instant = Instant.now(),
        mood: Int? = null,
        notes: String? = null
    ) {
        viewModelScope.launch {
            val currentPlan = (uiState.value as? HomeUiState.ActiveFasting)?.selectedPlan
            val result = coordinator.endFast(endTime = endTime, mood = mood, notes = notes)
            result.onSuccess { outcome ->
                when (outcome) {
                    is EndFastOutcome.Saved -> {
                        val saved = outcome.session
                        val actualEnd = saved.endTime ?: endTime
                        val durationSeconds = Duration.between(saved.startTime, actualEnd).seconds.coerceAtLeast(0L)
                        val highestPhase = getPhaseMilestone(durationSeconds / 3600L)
                        val plan = runCatching { planRepository.getPlanById(saved.planId) }.getOrNull() ?: currentPlan
                        val allSessions = runCatching { sessionRepository.getAllSessions() }.getOrDefault(emptyList())
                        val completedSessions = buildList {
                            addAll(allSessions.filter { it.endTime != null })
                            if (none { it.id == saved.id && saved.id != null } && saved.endTime != null) {
                                add(saved)
                            }
                        }
                        val updatedStreak = StreakCalculator.calculate(completedSessions)
                        val goalReached = plan?.let { durationSeconds >= it.fastingHours * 3600L } ?: false

                        _effects.send(
                            HomeEffect.ShowCompletionSummary(
                                CompletionSummary(
                                    durationSeconds = durationSeconds,
                                    highestPhase = highestPhase,
                                    updatedStreak = updatedStreak,
                                    goalReached = goalReached,
                                    planName = plan?.name ?: "16:8",
                                    completedSessionsCount = completedSessions.size,
                                    mood = saved.mood,
                                    startTime = saved.startTime,
                                    endTime = actualEnd,
                                    notes = saved.notes
                                )
                            )
                        )
                    }
                    is EndFastOutcome.DiscardedShort -> _effects.send(HomeEffect.ShowMessage(R.string.fast_discarded_toast))
                }
            }.onFailure { e ->
                _effects.send(HomeEffect.ShowError(e.message ?: "Failed to end fast"))
            }
        }
    }

    fun onCompletionSummaryDismissed(summary: CompletionSummary) {
        if (BuildConfig.IS_FOSS) return
        viewModelScope.launch {
            val nowMillis = Instant.now().toEpochMilli()
            val lastTimestamp = settingsRepository.getLastReviewPromptTimestamp()
            val lastVersion = settingsRepository.getLastReviewPromptVersion()
            val currentVersion = BuildConfig.VERSION_NAME
            val eligible = ReviewPromptPolicy.shouldPrompt(
                completedSessionsCount = summary.completedSessionsCount,
                isGoalReached = summary.goalReached,
                mood = summary.mood,
                nowMillis = nowMillis,
                lastPromptTimestampMillis = lastTimestamp,
                lastPromptVersion = lastVersion,
                currentAppVersion = currentVersion
            )
            if (eligible) {
                settingsRepository.recordReviewPromptAttempt(nowMillis, currentVersion)
                _effects.send(HomeEffect.RequestInAppReview)
            }
        }
    }

    fun requestInAppReview(activity: Activity) {
        reviewPromptManager.requestReview(activity)
    }

    fun onSelectPlan(plan: Plan) {
        val id = plan.id ?: return
        val isActive = uiState.value is HomeUiState.ActiveFasting
        viewModelScope.launch {
            val result = coordinator.switchPlan(id)
            result.onSuccess {
                if (isActive) {
                    _effects.send(HomeEffect.ShowPlanSwitched(plan.name))
                }
            }.onFailure { e ->
                _effects.send(HomeEffect.ShowError(e.message ?: "Failed to switch plan"))
            }
        }
    }

    fun onCreatePlan(name: String, fastingHours: Int, eatingHours: Int?) {
        viewModelScope.launch {
            val now = Instant.now()
            val planType = if (eatingHours == null) PlanType.TARGET else PlanType.DAILY
            val plan = Plan(
                id = null,
                name = name.trim(),
                planType = planType,
                fastingHours = fastingHours,
                eatingHours = eatingHours,
                isDefault = false,
                createdAt = now,
                updatedAt = now
            )
            val result = createPlanUseCase(plan)
            result.onSuccess { newId ->
                settingsRepository.setSelectedPlanId(newId)
            }.onFailure { e ->
                _effects.send(HomeEffect.ShowError(e.message ?: "Failed to create plan"))
            }
        }
    }

    fun onDeletePlan(planId: Long) {
        viewModelScope.launch {
            val result = deletePlanUseCase(planId)
            result.onSuccess {
                _effects.send(HomeEffect.ShowMessage(R.string.plan_deleted_toast))
            }.onFailure { e ->
                _effects.send(HomeEffect.ShowError(e.message ?: "Cannot delete plan"))
            }
        }
    }
}
