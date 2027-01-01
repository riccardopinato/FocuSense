package com.utilitylab.focussense.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.utilitylab.focussense.FocusSenseApp
import com.utilitylab.focussense.auth.GoogleAccountManager
import com.utilitylab.focussense.data.AppPreferences
import com.utilitylab.focussense.data.SessionDetailData
import com.utilitylab.focussense.data.local.FocusSessionEntity
import com.utilitylab.focussense.domain.BestConditionsEngine
import com.utilitylab.focussense.domain.BestConditionsProfile
import com.utilitylab.focussense.domain.ContextAnalytics
import com.utilitylab.focussense.domain.ContextAnalyticsEngine
import com.utilitylab.focussense.domain.ContinuityCalendar
import com.utilitylab.focussense.domain.EnvironmentMatch
import com.utilitylab.focussense.domain.FocusStrictness
import com.utilitylab.focussense.domain.GamificationEngine
import com.utilitylab.focussense.domain.GamificationProgress
import com.utilitylab.focussense.domain.HistoryReadRecovery
import com.utilitylab.focussense.domain.LiveSensorSnapshot
import com.utilitylab.focussense.domain.PersonalFocusProfile
import com.utilitylab.focussense.domain.PreferenceWriteErrors
import com.utilitylab.focussense.domain.PreferenceSnapshot
import com.utilitylab.focussense.domain.ProfileMutationCoordinator
import com.utilitylab.focussense.domain.ProfileRefreshRequests
import com.utilitylab.focussense.domain.SessionContext
import com.utilitylab.focussense.domain.SessionDetailRequests
import com.utilitylab.focussense.domain.SessionTagCodec
import com.utilitylab.focussense.domain.TemporalInsights
import com.utilitylab.focussense.domain.TemporalInsightsEngine
import com.utilitylab.focussense.domain.WeeklyGoalSettings
import com.utilitylab.focussense.monetization.MonetizationState
import com.utilitylab.focussense.service.FocusSessionService
import com.utilitylab.focussense.service.SensorStateBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

data class PreferenceBoundProgress(val preferences: AppPreferences, val progress: GamificationProgress)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as FocusSenseApp

    private val historyReadRecovery = HistoryReadRecovery()
    val historyReadAvailability = historyReadRecovery.availability

    val sessions: StateFlow<List<FocusSessionEntity>> =
        historyReadRecovery.observe(app.repository.sessions).stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            emptyList()
        )

    fun retryHistoryRead() = historyReadRecovery.retry()

    val preferences: StateFlow<PreferenceSnapshot<AppPreferences>> = app.preferenceSnapshot
    fun retryPreferenceRead() = app.retryPreferenceRead()

    private val preferenceWriteErrors = PreferenceWriteErrors()
    val preferenceWriteError = preferenceWriteErrors.failed

    val live: StateFlow<LiveSensorSnapshot> = SensorStateBus.live
    val runtime = SensorStateBus.runtime
    val monetization: StateFlow<MonetizationState> = app.monetization.state
    val activeSessionId: StateFlow<Long?> = SensorStateBus.activeSessionId
    val sessionError: StateFlow<String?> = SensorStateBus.sessionError
    val sessionAdmissionBusy = SensorStateBus.admission.busy

    private val profileRefreshRequests = ProfileRefreshRequests()
    private val _profile = MutableStateFlow(PersonalFocusProfile.generic())
    val personalProfile: StateFlow<PersonalFocusProfile> = _profile.asStateFlow()

    val temporalInsights: StateFlow<TemporalInsights> = sessions
        .map { TemporalInsightsEngine.build(it) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            TemporalInsights()
        )

    val contextAnalytics: StateFlow<ContextAnalytics> = sessions
        .map { ContextAnalyticsEngine.build(it) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ContextAnalytics()
        )

    // Cold flow: only runs while the progress screen is subscribed, and only
    // emits when the civil date or local timezone actually changes.
    private val continuityCalendar = flow {
        while (true) {
            emit(ContinuityCalendar.current())
            delay(30_000L)
        }
    }.distinctUntilChanged()

    val gamificationProgress: StateFlow<PreferenceBoundProgress?> = combine(
        sessions,
        personalProfile,
        preferences,
        continuityCalendar
    ) { sessionList, profile, snapshot, calendar ->
        val prefs = snapshot.currentValue ?: return@combine null
        val progress = GamificationEngine.build(
            sessions = sessionList,
            profile = profile,
            goals = WeeklyGoalSettings(
                sessionGoal = prefs.weeklySessionGoal,
                minuteGoal = prefs.weeklyMinuteGoal
            ),
            zoneId = calendar.zoneId,
            today = calendar.today
        )
        PreferenceBoundProgress(prefs, progress)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        null
    )

    val bestConditions: StateFlow<BestConditionsProfile> = sessions
        .map { BestConditionsEngine.build(it) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            BestConditionsProfile()
        )

    val environmentMatch: StateFlow<EnvironmentMatch> = combine(
        bestConditions,
        live
    ) { profile, snapshot ->
        BestConditionsEngine.environmentMatch(
            profile = profile,
            live = snapshot,
            availability = snapshot.sensorsAvailable
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        EnvironmentMatch()
    )

    private val detailRequests = SessionDetailRequests()
    private val _selectedSession = MutableStateFlow<SessionDetailData?>(null)
    val selectedSession: StateFlow<SessionDetailData?> = _selectedSession.asStateFlow()
    private val _detailError = MutableStateFlow<String?>(null)
    val detailError: StateFlow<String?> = _detailError.asStateFlow()

    init {
        if (activeSessionId.value == null) {
            viewModelScope.launch {
                val ticket = SensorStateBus.admission.beginRecovery() ?: return@launch
                try {
                    app.repository.recoverUnfinishedSessions()
                    refreshPersonalProfile()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    SensorStateBus.publishError("Impossibile recuperare le sessioni precedenti.")
                } finally {
                    SensorStateBus.admission.finishRecovery(ticket)
                }
            }
        }
    }

    fun refreshPersonalProfile() {
        viewModelScope.launch { refreshProfile() }
    }

    // All callers run in viewModelScope (Main), including committed rating/delete refreshes.
    private suspend fun refreshProfile(onFailure: () -> Unit = {}) {
        profileRefreshRequests.refresh(
            load = { app.repository.buildPersonalProfile() },
            publish = { _profile.value = it },
            onFailure = onFailure
        )
    }

    fun openSessionDetail(sessionId: Long) {
        val ticket = detailRequests.open(sessionId)
        _selectedSession.value = null
        _detailError.value = null
        viewModelScope.launch {
            detailRequests.read(
                ticket = ticket,
                load = { app.repository.sessionDetail(sessionId) },
                publish = { result ->
                    _selectedSession.value = result
                    if (result == null) {
                        _detailError.value = "Sessione non più disponibile. Verifica lo storico."
                    }
                },
                onFailure = {
                    _detailError.value = "Impossibile leggere il dettaglio. Tocca nuovamente la sessione per riprovare."
                }
            )
        }
    }

    fun closeSessionDetail() {
        detailRequests.close()
        _selectedSession.value = null
        _detailError.value = null
    }

    fun startSession(
        context: Context,
        minutes: Int? = null,
        sessionContext: SessionContext = SessionContext.WORK,
        tags: List<String> = emptyList(),
        strictness: FocusStrictness? = null,
        onStarted: (Long) -> Unit = {}
    ) {
        if (activeSessionId.value != null) return
        viewModelScope.launch {
            val p = preferences.value.currentValue ?: run {
                SensorStateBus.publishError("Preferenze non disponibili. Riprova prima di avviare.")
                return@launch
            }
            val plannedMinutes = minutes ?: p.defaultSessionMinutes
            val admittedStrictness = strictness ?: p.defaultStrictness
            val admission = SensorStateBus.admission
            val ticket = admission.beginStart() ?: return@launch
            var id: Long? = null
            var dispatched = false
            try {
                SensorStateBus.clearError()
                // The same admission owner excludes recovery and all other
                // starts, including service teardown, so any unfinished row
                // here is a previous interrupted/failed start, not a live one.
                app.repository.recoverUnfinishedSessions()
                app.repository.cleanupRawSamples()
                val createdId = app.repository.createSession(
                    plannedMinutes = plannedMinutes,
                    context = sessionContext,
                    tags = SessionTagCodec.normalize(tags),
                    strictness = admittedStrictness
                )
                id = createdId
                val intent = Intent(context, FocusSessionService::class.java).apply {
                    action = FocusSessionService.ACTION_START
                    putExtra(FocusSessionService.EXTRA_SESSION_ID, createdId)
                    putExtra(FocusSessionService.EXTRA_POSTURE_MINUTES, p.postureReminderMinutes)
                    putExtra(FocusSessionService.EXTRA_POSTURE_ENABLED, p.postureReminderEnabled)
                    putExtra(FocusSessionService.EXTRA_PLANNED_MINUTES, plannedMinutes)
                    putExtra(FocusSessionService.EXTRA_STRICTNESS, admittedStrictness.name)
                }
                check(admission.prepared(ticket, createdId))
                checkNotNull(context.startForegroundService(intent))
                dispatched = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!dispatched) {
                    // Existing failed-dispatch cleanup applies only to the
                    // row created by this request, not another active session.
                    id?.let { runCatching { app.repository.deleteSession(it) } }
                    SensorStateBus.publishError(
                        "Impossibile avviare la sessione. Verifica i permessi e riprova."
                    )
                }
            } finally {
                if (!dispatched) admission.cancelBeforeDispatch(ticket)
            }
            if (dispatched) id?.let(onStarted)
        }
    }

    fun stopSession(context: Context) {
        val id = activeSessionId.value ?: return
        runCatching {
            context.startService(
                Intent(context, FocusSessionService::class.java)
                    .setAction(FocusSessionService.ACTION_STOP)
                    .putExtra(FocusSessionService.EXTRA_SESSION_ID, id)
            )
        }.onFailure {
            SensorStateBus.publishError("Impossibile terminare la sessione correttamente.")
        }
    }

    suspend fun saveRatings(
        sessionId: Long,
        focus: Int?,
        posture: Int?,
        note: String
    ): Boolean {
        // A submission outside an open detail must not queue a latent dialog.
        val ticket = detailRequests.currentFor(sessionId)
        if (!app.repository.saveSelfRatings(sessionId, focus, posture, note)) return false
        // The committed rating must not be reported as failed because derived data cannot refresh.
        viewModelScope.launch {
            try {
                refreshProfile()
                if (ticket != null && detailRequests.accepts(ticket)) {
                    val result = app.repository.sessionDetail(sessionId)
                    if (detailRequests.accepts(ticket)) _selectedSession.value = result
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A later normal read can refresh derived data.
            }
        }
        return true
    }

    suspend fun deleteCompletedSession(expected: FocusSessionEntity): Boolean {
        // A stale list is not admission to a destructive operation. The DAO's
        // existing exact completed-row identity check remains a separate gate.
        if (!historyReadAvailability.value.isCurrent) return false
        val deleted = app.repository.deleteCompletedSession(expected)
        if (deleted) {
            if (detailRequests.invalidate(expected.id) || _selectedSession.value?.session?.id == expected.id) {
                _selectedSession.value = null
                _detailError.value = null
            }
            // Refresh derived data separately so a failure cannot change the confirmed delete result.
            viewModelScope.launch {
                refreshProfile(onFailure = {
                    SensorStateBus.publishError("Sessione eliminata; impossibile aggiornare il profilo.")
                })
            }
        }
        return deleted
    }

    private fun savePreference(write: suspend () -> Unit) {
        // Gate both caller admission and the deferred write. No automatic replay.
        val admitted = preferences.value.currentValue != null
        viewModelScope.launch {
            preferenceWriteErrors.save {
                check(admitted && preferences.value.currentValue != null) { "Preferences unavailable" }
                write()
            }
        }
    }

    fun dismissPreferenceWriteError() = preferenceWriteErrors.dismiss()

    fun setSessionMinutes(value: Int) {
        savePreference { app.preferences.setDefaultSessionMinutes(value) }
    }

    fun setDefaultStrictness(value: FocusStrictness) {
        savePreference { app.preferences.setDefaultStrictness(value) }
    }

    fun setFocusDisplayEnabled(enabled: Boolean) {
        savePreference { app.preferences.setFocusDisplayEnabled(enabled) }
    }

    fun completeOnboarding() {
        savePreference { app.preferences.setOnboardingComplete(true) }
    }

    fun setPostureReminder(enabled: Boolean, minutes: Int) {
        savePreference { app.preferences.setPostureReminder(enabled, minutes) }
    }

    fun setPostureReminderEnabled(enabled: Boolean) {
        savePreference { app.preferences.setPostureReminderEnabled(enabled) }
    }

    fun setPostureReminderMinutes(minutes: Int) {
        savePreference { app.preferences.setPostureReminderMinutes(minutes) }
    }

    fun setContinuityFeedbackEnabled(enabled: Boolean) {
        savePreference { app.preferences.setContinuityFeedbackEnabled(enabled) }
    }

    fun setWeeklyGoals(sessionGoal: Int, minuteGoal: Int) {
        savePreference { app.preferences.setWeeklyGoals(sessionGoal, minuteGoal) }
    }

    private val profileMutations = ProfileMutationCoordinator()

    suspend fun linkGoogleProfile(activity: Activity, serverClientId: String): ProfileMutationCoordinator.Outcome {
        if (preferences.value.currentValue == null) return ProfileMutationCoordinator.Outcome.SIGN_IN_FAILED
        return profileMutations.link(
            signIn = {
                check(preferences.value.currentValue != null) { "Preferences unavailable" }
                GoogleAccountManager(activity).signIn(serverClientId)
            },
            save = { profile ->
                check(preferences.value.currentValue != null) { "Preferences unavailable" }
                app.preferences.saveGoogleProfile(
                    profile.uniqueId, profile.email, profile.displayName, profile.photoUri
                )
            }
        )
    }

    suspend fun unlinkGoogleProfile(activity: Activity): ProfileMutationCoordinator.Outcome {
        if (preferences.value.currentValue == null) return ProfileMutationCoordinator.Outcome.CLEAR_FAILED
        return profileMutations.unlink(
            clearCredential = { GoogleAccountManager(activity).signOut() },
            clearLocal = {
                check(preferences.value.currentValue != null) { "Preferences unavailable" }
                app.preferences.clearGoogleProfile()
            }
        )
    }

    fun canRequestAdsNow() = activeSessionId.value == null && app.monetization.canRequestAdsNow()

    fun purchasePro(activity: Activity) {
        app.monetization.purchasePro(activity)
    }

    fun restorePurchases() {
        app.monetization.restorePurchases()
    }

    fun showPrivacyOptions(activity: Activity) {
        app.monetization.showPrivacyOptions(activity)
    }

    fun refreshConsent(activity: Activity) {
        app.monetization.refreshConsent(activity)
    }

    fun clearSessionError() {
        SensorStateBus.clearError()
    }
}
