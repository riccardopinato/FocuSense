package com.utilitylab.focussense.ui.screens

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.utilitylab.focussense.data.local.FocusSessionEntity
import com.utilitylab.focussense.domain.FocusCoreStage
import com.utilitylab.focussense.domain.FocusRuntimeSnapshot
import com.utilitylab.focussense.domain.SessionStatus
import com.utilitylab.focussense.domain.LiveSensorSnapshot
import com.utilitylab.focussense.ui.MainViewModel
import com.utilitylab.focussense.ui.components.FocusCoreVisual
import com.utilitylab.focussense.ui.components.NeonCard
import com.utilitylab.focussense.ui.components.NeonMetricCard
import com.utilitylab.focussense.ui.components.NeonOutlineButton
import com.utilitylab.focussense.ui.components.NeonPrimaryButton
import com.utilitylab.focussense.ui.components.NeonSectionHeader
import com.utilitylab.focussense.ui.theme.FocuSenseCyan
import com.utilitylab.focussense.ui.theme.FocuSenseDanger
import com.utilitylab.focussense.ui.theme.FocuSenseGreen
import com.utilitylab.focussense.ui.theme.FocuSensePurple
import com.utilitylab.focussense.ui.theme.FocuSenseText
import com.utilitylab.focussense.ui.theme.FocuSenseTextMuted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val PastelMint = Color(0xFFA8E6CF)
private val PastelSky = Color(0xFFAEC6FF)
private val PastelLavender = Color(0xFFCDB4DB)
private val PastelRose = Color(0xFFF3B7C8)

@Composable
fun SessionScreen(
    vm: MainViewModel,
    activeSessionId: Long?,
    close: () -> Unit
) {
    val live by vm.live.collectAsStateWithLifecycle()
    val runtime by vm.runtime.collectAsStateWithLifecycle()
    val snapshot by vm.preferences.collectAsStateWithLifecycle()
    // A genuine last display preference survives temporary read failures.
    // Unknown initial state uses the detailed display with Stop visible.
    val focusDisplayEnabled = snapshot.value?.focusDisplayEnabled == true
    val error by vm.sessionError.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val historyAvailability by vm.historyReadAvailability.collectAsStateWithLifecycle()
    val admissionBusy by vm.sessionAdmissionBusy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val sessionForRating = rememberSaveable { mutableStateOf<Long?>(activeSessionId) }
    val showRating = rememberSaveable { mutableStateOf(false) }
    val controlsVisible = remember { mutableStateOf(false) }

    LaunchedEffect(activeSessionId, error) {
        when {
            error != null -> showRating.value = false
            activeSessionId != null -> {
                sessionForRating.value = activeSessionId
                showRating.value = false
            }
        }
    }

    val completedSession = sessionForRating.value?.let { sessionId ->
        sessions.firstOrNull { it.id == sessionId && it.endedAt != null }
    }

    BackHandler(enabled = activeSessionId != null) {
        controlsVisible.value = true
    }

    FocusDisplayWindowEffect(
        activity = activity,
        enabled = activeSessionId != null && focusDisplayEnabled
    )

    when {
        error != null && activeSessionId == null -> {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.Center
            ) {
                NeonCard(
                    modifier = Modifier.fillMaxWidth(),
                    accent = FocuSenseDanger
                ) {
                    Text(
                        "Sessione interrotta",
                        style = MaterialTheme.typography.titleLarge,
                        color = FocuSenseText
                    )
                    Text(error ?: "Errore sconosciuto", color = FocuSenseTextMuted)
                    NeonPrimaryButton(
                        text = "Torna alla Home",
                        onClick = {
                            vm.clearSessionError()
                            close()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        activeSessionId != null && focusDisplayEnabled -> {
            AmoledFocusDisplay(
                runtime = runtime,
                controlsVisible = controlsVisible.value,
                onToggleControls = {
                    controlsVisible.value = !controlsVisible.value
                },
                onStop = { vm.stopSession(context) }
            )
        }

        activeSessionId != null -> {
            DetailedFocusDisplay(
                live = live,
                runtime = runtime,
                onStop = { vm.stopSession(context) }
            )
        }

        completedSession != null && !showRating.value -> {
            SessionResultScreen(
                session = completedSession,
                onContinue = { showRating.value = true }
            )
        }

        !showRating.value || sessionForRating.value == null -> {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (!admissionBusy && !historyAvailability.isCurrent) "Riepilogo non disponibile"
                        else "Finalizzo la sessione…",
                        color = FocuSenseTextMuted
                    )
                    if (activeSessionId == null && !admissionBusy &&
                        (sessionForRating.value == null || !historyAvailability.isCurrent)
                    ) {
                        TextButton(onClick = close) { Text("Torna alla Home") }
                    }
                }
            }
        }
    }

    val ratingId = sessionForRating.value
    if (showRating.value && ratingId != null && activeSessionId == null && error == null) {
        val finishRating: () -> Unit = {
            if (sessionForRating.value == ratingId && vm.activeSessionId.value == null && vm.sessionError.value == null) {
                sessionForRating.value = null
                showRating.value = false
                close()
            }
        }
        RatingDialog(
            sessionId = ratingId,
            onSave = { focus, note -> vm.saveRatings(ratingId, focus, null, note) },
            onSaved = finishRating,
            onSkip = finishRating
        )
    }
}

@Composable
private fun FocusDisplayWindowEffect(
    activity: Activity?,
    enabled: Boolean
) {
    DisposableEffect(activity, enabled) {
        if (activity == null || !enabled) {
            return@DisposableEffect onDispose { }
        }

        val window = activity.window
        val previousBrightness = window.attributes.screenBrightness

        val insetsController =
            WindowCompat.getInsetsController(window, window.decorView)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = 0.08f
        }
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
        insetsController.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        onDispose {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply {
                screenBrightness = previousBrightness
            }
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun AmoledFocusDisplay(
    runtime: FocusRuntimeSnapshot,
    controlsVisible: Boolean,
    onToggleControls: () -> Unit,
    onStop: () -> Unit
) {
    val accent = when {
        runtime.integrityScore >= 92 -> PastelMint
        runtime.integrityScore >= 75 -> PastelSky
        runtime.integrityScore >= 55 -> PastelLavender
        else -> PastelRose
    }

    val drift = when ((runtime.elapsedSeconds / 60L) % 4L) {
        0L -> (-2).dp to (-1).dp
        1L -> 2.dp to (-1).dp
        2L -> 1.dp to 2.dp
        else -> (-1).dp to 2.dp
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(onClick = onToggleControls),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .offset(x = drift.first, y = drift.second)
                .padding(horizontal = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                formatTimer(runtime.remainingSeconds),
                style = MaterialTheme.typography.displayLarge,
                color = Color(0xFFDCE6F2)
            )

            Spacer(Modifier.height(26.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(Color(0xFF0B0E12))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(runtime.remainingFraction.coerceIn(0f, 1f))
                        .height(5.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    accent.copy(alpha = .48f),
                                    accent.copy(alpha = .92f)
                                )
                            )
                        )
                )
            }

            Spacer(Modifier.height(14.dp))

            Text(
                "Integrity ${runtime.integrityScore}%",
                style = MaterialTheme.typography.labelMedium,
                color = accent.copy(alpha = .72f)
            )

            if (controlsVisible) {
                Spacer(Modifier.height(34.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${runtime.pickupCount} pickup",
                        color = Color(0xFF7D8796),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "${runtime.foregroundBreakCount} uscite",
                        color = Color(0xFF7D8796),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    "Termina sessione",
                    modifier = Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .clickable(onClick = onStop)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    color = Color(0xFF788294),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun DetailedFocusDisplay(
    live: LiveSensorSnapshot,
    runtime: FocusRuntimeSnapshot,
    onStop: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeonSectionHeader(
            title = "Sessione live",
            subtitle = "${runtime.strictness.label} · ${formatTimer(runtime.remainingSeconds)} rimanenti"
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FocusCoreVisual(
                stage = runtime.coreStage,
                integrity = runtime.integrityScore
            )
            Column {
                Text(
                    "${runtime.integrityScore}%",
                    style = MaterialTheme.typography.displaySmall,
                    color = FocuSenseGreen
                )
                Text("Focus Integrity", color = FocuSenseTextMuted)
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NeonMetricCard(
                "Rumore",
                if (live.sensorsAvailable.microphone) "${live.noiseDbfs.toInt()} dBFS" else "N/D",
                Modifier.weight(1f),
                accent = FocuSenseCyan
            )
            NeonMetricCard(
                "Luce",
                if (live.sensorsAvailable.light) "${live.lightLux.toInt()} lux" else "N/D",
                Modifier.weight(1f),
                accent = FocuSenseGreen
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NeonMetricCard(
                "Pickup",
                runtime.pickupCount.toString(),
                Modifier.weight(1f),
                accent = FocuSensePurple
            )
            NeonMetricCard(
                "Fuori app",
                runtime.foregroundBreakCount.toString(),
                Modifier.weight(1f),
                accent = FocuSensePurple
            )
        }

        NeonPrimaryButton(
            text = "Termina sessione",
            subtitle = "Il Core verrà salvato in base ai progressi raggiunti",
            onClick = onStop,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SessionResultScreen(
    session: FocusSessionEntity,
    onContinue: () -> Unit
) {
    val stage = FocusCoreStage.fromKey(session.coreStageKey)
    val status = SessionStatus.fromKey(session.sessionStatusKey)

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            if (status == SessionStatus.COMPLETED) "FOCUS CORE CREATO" else "SESSIONE INTERROTTA",
            style = MaterialTheme.typography.labelLarge,
            color = if (status == SessionStatus.COMPLETED) FocuSenseGreen else FocuSensePurple
        )

        Spacer(Modifier.height(18.dp))

        FocusCoreVisual(
            stage = stage,
            integrity = session.integrityScore ?: 0,
            size = 180.dp
        )

        Spacer(Modifier.height(16.dp))

        Text(
            stage.label,
            style = MaterialTheme.typography.headlineMedium,
            color = FocuSenseText
        )
        Text(
            "${session.growthPoints} punti crescita",
            color = FocuSenseTextMuted
        )

        Spacer(Modifier.height(22.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NeonMetricCard(
                title = "Integrity",
                value = session.integrityScore?.let { "$it%" } ?: "—",
                modifier = Modifier.weight(1f),
                accent = FocuSenseGreen
            )
            NeonMetricCard(
                title = "Ambiente",
                value = session.environmentScore?.let { "$it/100" } ?: "—",
                modifier = Modifier.weight(1f),
                accent = FocuSenseCyan
            )
            NeonMetricCard(
                title = "Pickup",
                value = session.pickupCount.toString(),
                modifier = Modifier.weight(1f),
                accent = FocuSensePurple
            )
        }

        if (session.screenOffSeconds >= 60L) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Deep Focus · ${formatTimer(session.screenOffSeconds)} a schermo spento",
                color = FocuSenseGreen,
                style = MaterialTheme.typography.labelLarge
            )
        }

        Spacer(Modifier.height(24.dp))

        NeonPrimaryButton(
            text = "Continua",
            subtitle = "Dai un voto al focus per migliorare le tue Best Conditions",
            onClick = onContinue,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun RatingDialog(
    sessionId: Long,
    onSave: suspend (Int, String) -> Boolean,
    onSaved: () -> Unit,
    onSkip: () -> Unit
) {
    val focus = rememberSaveable(sessionId) { mutableIntStateOf(4) }
    val note = rememberSaveable(sessionId) { mutableStateOf("") }
    val saving = remember(sessionId) { mutableStateOf(false) }
    val saveError = remember(sessionId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!saving.value) onSkip() },
        title = {
            Text(
                "Quanto eri concentrato?",
                color = FocuSenseText
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Focus percepito: ${focus.intValue}/5",
                    color = FocuSenseTextMuted
                )
                Slider(
                    value = focus.intValue.toFloat(),
                    onValueChange = { focus.intValue = it.toInt() },
                    valueRange = 1f..5f,
                    steps = 3,
                    enabled = !saving.value
                )
                OutlinedTextField(
                    value = note.value,
                    enabled = !saving.value,
                    onValueChange = { note.value = it.take(500) },
                    label = { Text("Nota facoltativa") }
                )
                saveError.value?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = !saving.value,
                onClick = {
                    if (!saving.value) {
                        val submittedFocus = focus.intValue
                        val submittedNote = note.value
                        saving.value = true
                        saveError.value = null
                        scope.launch {
                            try {
                                if (onSave(submittedFocus, submittedNote)) {
                                    onSaved()
                                } else {
                                    saveError.value = "Sessione non più disponibile. Nessuna valutazione salvata."
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                saveError.value = "Salvataggio non confermato. Puoi riprovare."
                            } finally {
                                saving.value = false
                            }
                        }
                    }
                }
            ) {
                Text(if (saving.value) "Salvataggio…" else "Salva")
            }
        },
        dismissButton = {
            TextButton(enabled = !saving.value, onClick = { if (!saving.value) onSkip() }) { Text("Salta") }
        }
    )
}

private fun formatTimer(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val secs = safe % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, secs)
    } else {
        "%02d:%02d".format(minutes, secs)
    }
}
