package com.utilitylab.focussense.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.utilitylab.focussense.FocusSenseApp
import com.utilitylab.focussense.MainActivity
import com.utilitylab.focussense.data.local.SensorSampleEntity
import com.utilitylab.focussense.domain.FocusCoreStage
import com.utilitylab.focussense.domain.FocusIntegrityEngine
import com.utilitylab.focussense.domain.FocusRuntimeSnapshot
import com.utilitylab.focussense.domain.FocusScoreEngine
import com.utilitylab.focussense.domain.FocusSessionStopClaim
import com.utilitylab.focussense.domain.FocusSessionTiming
import com.utilitylab.focussense.domain.cancelAndAwaitSessionWorkers
import com.utilitylab.focussense.domain.runCriticalSessionWorker
import com.utilitylab.focussense.domain.postOptionalSessionReminder
import com.utilitylab.focussense.domain.loadOptionalSessionProfile
import com.utilitylab.focussense.domain.mayPublishSessionProfile
import com.utilitylab.focussense.domain.FocusSessionAdmission.StopDecision
import com.utilitylab.focussense.domain.FocusStrictness
import com.utilitylab.focussense.domain.LiveSensorSnapshot
import com.utilitylab.focussense.domain.PersonalFocusProfile
import com.utilitylab.focussense.domain.SensorAvailability
import com.utilitylab.focussense.domain.SessionStatus
import com.utilitylab.focussense.sensors.AmbientAudioMonitor
import com.utilitylab.focussense.sensors.SensorFusionMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max

class FocusSessionService : Service() {
    companion object {
        const val ACTION_START = "com.utilitylab.focussense.START_FOCUS_SESSION"
        const val ACTION_STOP = "com.utilitylab.focussense.STOP_FOCUS_SESSION"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_POSTURE_MINUTES = "posture_minutes"
        const val EXTRA_POSTURE_ENABLED = "posture_enabled"
        const val EXTRA_PLANNED_MINUTES = "planned_minutes"
        const val EXTRA_STRICTNESS = "strictness"

        private const val CHANNEL_SESSION = "focus_session"
        private const val CHANNEL_POSTURE = "posture_reminders"
        private const val NOTIFICATION_ID = 4001
        private const val POSTURE_NOTIFICATION_ID = 4002
        private const val TICK_MS = 1_000L
        private const val SAMPLE_MS = 5_000L
        private const val PICKUP_COOLDOWN_SECONDS = 8L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val terminalScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sessionJob: Job? = null
    private var postureJob: Job? = null
    private var profileJob: Job? = null

    private lateinit var audio: AmbientAudioMonitor
    private lateinit var sensors: SensorFusionMonitor

    private var wakeLock: PowerManager.WakeLock? = null
    private var sessionId: Long = -1L
    private var admittedSessionId: Long? = null
    private var postureReminderCount = 0
    @Volatile private var personalProfile = PersonalFocusProfile.generic()
    private val stopClaim = FocusSessionStopClaim()
    private var audioActive = false

    private var startedRealtime = 0L
    private var plannedSeconds = 0L
    private var strictness = FocusStrictness.STANDARD
    private var unstableSeconds = 0L
    private var pickupCount = 0
    private var foregroundBreakCount = 0
    private var backgroundSeconds = 0L
    private var screenOffSeconds = 0L
    private var wasUnstable = false
    private var wasDistracted = false
    private var lastPickupSecond = Long.MIN_VALUE / 4
    private var lastPersistSecond = -1L
    private var lastObservedSecond = 0L

    private val app: FocusSenseApp get() = application as FocusSenseApp

    override fun onCreate() {
        super.onCreate()
        audio = AmbientAudioMonitor(this)
        sensors = SensorFusionMonitor(this)
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(
                id = intent.getLongExtra(EXTRA_SESSION_ID, -1L),
                startId = startId,
                postureMinutes = intent.getIntExtra(EXTRA_POSTURE_MINUTES, 30),
                postureEnabled = intent.getBooleanExtra(EXTRA_POSTURE_ENABLED, false),
                plannedMinutes = intent.getIntExtra(EXTRA_PLANNED_MINUTES, 50),
                strictness = FocusStrictness.fromKey(
                    intent.getStringExtra(EXTRA_STRICTNESS)
                )
            )
            ACTION_STOP -> {
                val requestedId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
                    .takeIf { it > 0L }
                when (SensorStateBus.admission.stopDecision(admittedSessionId, requestedId)) {
                    StopDecision.OWNED_SESSION -> stopSession(SessionStatus.ABANDONED)
                    StopDecision.THIS_START_REQUEST_ONLY -> stopSelf(startId)
                    StopDecision.IGNORE -> Unit
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startSession(
        id: Long,
        startId: Int,
        postureMinutes: Int,
        postureEnabled: Boolean,
        plannedMinutes: Int,
        strictness: FocusStrictness
    ) {
        if (sessionJob != null || stopClaim.isClaimed()) return
        if (id <= 0L) {
            if (admittedSessionId == null) stopSelf(startId)
            return
        }
        if (!SensorStateBus.admission.acceptServiceStart(id)) {
            // A queued service intent may outlive its originating process.
            // No current reservation: stop before touching sensors or claiming
            // protection. Unfinished rows remain for normal recovery.
            stopSelf(startId)
            return
        }
        admittedSessionId = id

        sessionId = id
        postureReminderCount = 0
        personalProfile = PersonalFocusProfile.generic()
        audioActive = false
        this.strictness = strictness
        plannedSeconds = plannedMinutes.coerceIn(5, 180) * 60L
        startedRealtime = SystemClock.elapsedRealtime()
        unstableSeconds = 0
        pickupCount = 0
        foregroundBreakCount = 0
        backgroundSeconds = 0
        screenOffSeconds = 0
        wasUnstable = false
        wasDistracted = false
        lastPickupSecond = Long.MIN_VALUE / 4
        lastPersistSecond = -1L
        lastObservedSecond = 0L

        SensorStateBus.clearError()
        SensorStateBus.setActiveSession(id)
        SensorStateBus.publishRuntime(
            FocusRuntimeSnapshot(
                plannedSeconds = plannedSeconds,
                strictness = strictness
            )
        )

        try {
            val notification = buildSessionNotification("Focus Integrity 100%")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }

            acquireWakeLock()
            audioActive = audio.start()
            sensors.start()
        } catch (t: Throwable) {
            failStart(id, t)
            return
        }

        profileJob = scope.launch(Dispatchers.IO) {
            // Calibration is optional; a failed history read must not tear down
            // an already running session. The generic profile remains usable.
            val loaded = loadOptionalSessionProfile {
                app.repository.buildPersonalProfile()
            } ?: return@launch
            // Serialize publication with startup, the terminal claim and destruction.
            withContext(Dispatchers.Main.immediate) {
                if (mayPublishSessionProfile(id, sessionId, admittedSessionId, stopClaim.isClaimed())) {
                    personalProfile = loaded
                }
            }
        }

        sessionJob = scope.launch {
            // Failure in a sensor/Room/notification tick must not leave the
            // foreground session running with a frozen timer and wake lock.
            runCriticalSessionWorker(onFailure = {
                stopSession(SessionStatus.INTERRUPTED)
            }) {
                while (isActive && !stopClaim.isClaimed()) {
                    val elapsed = elapsedForSession()
                    val tickProfile = personalProfile

                    if (FocusSessionTiming.shouldObserve(lastObservedSecond, elapsed)) {
                        updateBehavior(elapsed, tickProfile)
                        lastObservedSecond = elapsed
                    }

                    val snapshot = buildSnapshot(tickProfile)
                    val runtime = buildRuntime(elapsed)
                    SensorStateBus.publish(snapshot)
                    SensorStateBus.publishRuntime(runtime)

                    if (
                        lastPersistSecond < 0L ||
                        elapsed - lastPersistSecond >= SAMPLE_MS / 1000L
                    ) {
                        app.repository.addSample(snapshot.toEntity(sessionId))
                        lastPersistSecond = elapsed
                    }

                    if (!isActive || stopClaim.isClaimed()) break
                    updateForegroundText(runtime)

                    if (elapsed >= plannedSeconds) {
                        stopSession(SessionStatus.COMPLETED)
                        break
                    }

                    delay(TICK_MS)
                }
            }
        }

        if (postureEnabled) {
            postureJob = scope.launch {
                val delayMs = postureMinutes.coerceIn(10, 120) * 60_000L
                while (isActive && !stopClaim.isClaimed()) {
                    delay(delayMs)
                    // Serialize the optional notification with terminal claim.
                    // A failed post is not a failed focus session or a reminder count.
                    withContext(Dispatchers.Main.immediate) {
                        if (!stopClaim.isClaimed() && postOptionalSessionReminder(::showPostureReminder)) {
                            postureReminderCount++
                        }
                    }
                }
            }
        }
    }

    private fun elapsedForSession(): Long = FocusSessionTiming.elapsedSeconds(
        startedRealtimeMs = startedRealtime,
        nowRealtimeMs = SystemClock.elapsedRealtime(),
        plannedSeconds = plannedSeconds
    )

    private fun finalRuntimeSnapshot(): FocusRuntimeSnapshot =
        SensorStateBus.runtime.value.copy(
            elapsedSeconds = elapsedForSession(),
            plannedSeconds = plannedSeconds
        )

    private fun updateBehavior(elapsed: Long, profile: PersonalFocusProfile) {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val interactive = pm.isInteractive
        val foreground = SensorStateBus.appForeground.value

        if (!interactive) {
            screenOffSeconds++
            wasDistracted = false
        } else {
            val distracted = !foreground
            if (distracted) {
                backgroundSeconds++
                if (!wasDistracted) foregroundBreakCount++
            }
            wasDistracted = distracted
        }

        val motionPeak = sensors.consumePeakMotion()
        val personalizedTrigger = profile.targets.stableMotionIndex + 5f
        val threshold = max(strictness.motionTrigger, personalizedTrigger)
        val unstable = sensors.availability.accelerometer && motionPeak >= threshold

        if (unstable) unstableSeconds++

        if (
            unstable &&
            !wasUnstable &&
            elapsed >= 5L &&
            elapsed - lastPickupSecond >= PICKUP_COOLDOWN_SECONDS
        ) {
            pickupCount++
            lastPickupSecond = elapsed
        }
        wasUnstable = unstable
    }

    private fun currentAvailability(): SensorAvailability =
        sensors.availability.copy(microphone = audioActive && audio.active)

    private fun buildSnapshot(profile: PersonalFocusProfile): LiveSensorSnapshot {
        val noise = audio.currentDbfs
        val light = sensors.lightLux
        val motion = sensors.motionIndex
        val availability = currentAvailability()

        return LiveSensorSnapshot(
            timestamp = System.currentTimeMillis(),
            noiseDbfs = noise,
            lightLux = light,
            motionIndex = motion,
            gyroMagnitude = sensors.gyroMagnitude,
            faceUp = sensors.faceUp,
            deviceStable = availability.accelerometer &&
                motion < max(
                    strictness.motionTrigger,
                    profile.targets.stableMotionIndex + 5f
                ),
            focusScore = FocusScoreEngine.liveScore(
                noiseDbfs = noise,
                lightLux = light,
                motionIndex = motion,
                targets = profile.targets,
                availability = availability,
                weights = profile.weights
            ),
            sensorsAvailable = availability
        )
    }

    private fun buildRuntime(elapsed: Long): FocusRuntimeSnapshot {
        val integrity = FocusIntegrityEngine.calculate(
            elapsedSeconds = elapsed,
            unstableSeconds = unstableSeconds,
            pickupCount = pickupCount,
            foregroundBreakCount = foregroundBreakCount,
            backgroundSeconds = backgroundSeconds,
            strictness = strictness
        )
        val unstablePercent =
            if (elapsed > 0L) unstableSeconds * 100f / elapsed else 0f

        val provisionalGrowth = FocusIntegrityEngine.growthPoints(
            elapsedSeconds = elapsed,
            plannedSeconds = plannedSeconds,
            integrityScore = integrity,
            screenOffSeconds = screenOffSeconds,
            status = SessionStatus.COMPLETED
        )
        val stage = FocusIntegrityEngine.coreStage(
            growthPoints = provisionalGrowth,
            integrityScore = integrity,
            status = SessionStatus.COMPLETED
        ).let {
            if (it == FocusCoreStage.PRISM && elapsed < plannedSeconds) {
                FocusCoreStage.NOVA
            } else {
                it
            }
        }

        return FocusRuntimeSnapshot(
            elapsedSeconds = elapsed,
            plannedSeconds = plannedSeconds,
            integrityScore = integrity,
            unstableSeconds = unstableSeconds,
            unstablePercent = unstablePercent,
            pickupCount = pickupCount,
            foregroundBreakCount = foregroundBreakCount,
            backgroundSeconds = backgroundSeconds,
            screenOffSeconds = screenOffSeconds,
            strictness = strictness,
            coreStage = stage
        )
    }

    private fun LiveSensorSnapshot.toEntity(id: Long) = SensorSampleEntity(
        sessionId = id,
        timestamp = timestamp,
        noiseDbfs = noiseDbfs,
        lightLux = lightLux,
        motionIndex = motionIndex,
        gyroMagnitude = gyroMagnitude,
        deviceStable = deviceStable,
        faceUp = faceUp
    )

    private fun stopSession(requestedStatus: SessionStatus) {
        // All lifecycle decisions are serialized on main. If Android
        // destroys the service before this queued request runs, onDestroy
        // starts its own INTERRUPTED terminal request instead.
        scope.launch(Dispatchers.Main.immediate) {
            beginTerminal(requestedStatus)
        }
    }

    private fun beginTerminal(requestedStatus: SessionStatus) {
        if (!stopClaim.tryClaim()) return
        val id = sessionId
        val stoppedAt = System.currentTimeMillis()
        val runtime = finalRuntimeSnapshot()
        val terminalProfile = personalProfile
        cancelProfileLookup()
        val availability =
            if (::sensors.isInitialized) currentAvailability()
            else SensorAvailability()
        val tick = sessionJob
        val posture = postureJob
        sessionJob = null
        postureJob = null

        // This scope owns only terminal persistence. It deliberately survives
        // Android onDestroy; admission remains reserved until both teardown
        // and persistence have completed. Process death still uses recovery.
        terminalScope.launch {
            val saved = try {
                cancelAndAwaitSessionWorkers(tick, posture) {
                    runCatching { audio.stop() }
                    runCatching { sensors.stop() }
                    runCatching { releaseWakeLock() }
                }
                if (id > 0) {
                    withContext(Dispatchers.IO) {
                        if (requestedStatus == SessionStatus.INTERRUPTED) {
                            withTimeoutOrNull(1_500L) {
                                app.repository.finalizeSession(
                                    sessionId = id,
                                    postureReminderCount = postureReminderCount,
                                    profile = terminalProfile,
                                    availability = availability,
                                    runtime = runtime,
                                    stoppedAt = stoppedAt,
                                    requestedStatus = requestedStatus
                                )
                            } ?: false
                        } else {
                            app.repository.finalizeSession(
                                sessionId = id,
                                postureReminderCount = postureReminderCount,
                                profile = terminalProfile,
                                availability = availability,
                                runtime = runtime,
                                stoppedAt = stoppedAt,
                                requestedStatus = requestedStatus
                            )
                        }
                    }
                } else true
            } catch (_: Exception) {
                // A failed terminal operation must release only after teardown,
                // leaving the unfinished row eligible for normal recovery.
                false
            }
            if (!saved) SensorStateBus.publishError(
                "Impossibile salvare correttamente la sessione. Verrà tentato il recupero."
            ) else if (requestedStatus == SessionStatus.INTERRUPTED) {
                SensorStateBus.publishError(
                    "La sessione è stata interrotta dal sistema e salvata come incompleta."
                )
            }
            finishTerminal()
        }
    }

    private fun failStart(id: Long, error: Throwable) {
        if (!stopClaim.tryClaim()) return
        cancelProfileLookup()
        val tick = sessionJob
        val posture = postureJob
        sessionJob = null
        postureJob = null
        SensorStateBus.publishError(
            when (error) {
                is SecurityException ->
                    "Permesso microfono non disponibile: la sessione non è stata avviata."
                else ->
                    "Impossibile avviare l'analisi dei sensori. Riprova."
            }
        )
        SensorStateBus.setActiveSession(null)
        SensorStateBus.reset()
        terminalScope.launch {
            cancelAndAwaitSessionWorkers(tick, posture) {
                runCatching { audio.stop() }
                runCatching { sensors.stop() }
                runCatching { releaseWakeLock() }
            }
            // Failed startup cleanup must also outlive service destruction.
            try {
                withContext(Dispatchers.IO) { app.repository.deleteSession(id) }
            } catch (_: Exception) {
                // A failed row cleanup is recovered on the next admitted start.
                SensorStateBus.publishError("Avvio non riuscito; verrà tentato il recupero della sessione.")
            }
            finishTerminal()
        }
    }

    private fun cancelProfileLookup() {
        // Optional computation never delays terminal persistence or resource teardown.
        profileJob?.cancel()
        profileJob = null
    }

    private fun finishTerminal() {
        sessionId = -1L
        audioActive = false
        if (stopClaim.finishPersistence()) releaseAdmission()
        if (!stopClaim.isDestroyed()) {
            SensorStateBus.setActiveSession(null)
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } finally {
                stopSelf()
            }
        }
        terminalScope.cancel()
    }

    private fun releaseAdmission() {
        admittedSessionId?.let { id ->
            admittedSessionId = null
            SensorStateBus.setActiveSession(null)
            SensorStateBus.reset()
            SensorStateBus.admission.finishService(id)
        }
    }

    private fun updateForegroundText(runtime: FocusRuntimeSnapshot) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            buildSessionNotification(
                "Integrity ${runtime.integrityScore}% · ${formatTime(runtime.remainingSeconds)}"
            )
        )
    }

    private fun formatTime(seconds: Long): String {
        val mins = seconds / 60
        val secs = seconds % 60
        return "%02d:%02d".format(mins, secs)
    }

    private fun buildSessionNotification(text: String) =
        NotificationCompat.Builder(this, CHANNEL_SESSION)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("FocuSense attivo")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(mainPendingIntent())
            .addAction(
                android.R.drawable.ic_media_pause,
                "Termina",
                PendingIntent.getService(
                    this,
                    12,
                    Intent(this, FocusSessionService::class.java)
                        .setAction(ACTION_STOP)
                        .setData(Uri.fromParts("focussense-stop", sessionId.toString(), null))
                        .putExtra(EXTRA_SESSION_ID, sessionId),
                    PendingIntent.FLAG_UPDATE_CURRENT or
                        PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()

    private fun showPostureReminder() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            POSTURE_NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_POSTURE)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Micro-break")
                .setContentText(
                    "Se serve, rilassa spalle e sguardo per qualche secondo."
                )
                .setAutoCancel(true)
                .setContentIntent(mainPendingIntent())
                .build()
        )
    }

    private fun mainPendingIntent() = PendingIntent.getActivity(
        this,
        10,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun acquireWakeLock() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "FocuSense::Session"
        ).apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SESSION,
                "Sessione Focus",
                NotificationManager.IMPORTANCE_LOW
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_POSTURE,
                "Micro-break",
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    override fun onDestroy() {
        cancelProfileLookup()
        if (sessionId > 0 && !stopClaim.isClaimed()) {
            beginTerminal(SessionStatus.INTERRUPTED)
        }
        // Terminal work cancels/stops its workers before its first await.
        // For an unowned/no-start instance the local resources are harmless.
        if (!stopClaim.isClaimed()) {
            sessionJob?.cancel()
            postureJob?.cancel()
            runCatching { audio.stop() }
            runCatching { sensors.stop() }
            runCatching { releaseWakeLock() }
            terminalScope.cancel()
        }
        scope.cancel()
        super.onDestroy()
        if (stopClaim.finishDestruction()) releaseAdmission()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
