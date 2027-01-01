package com.utilitylab.focussense.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.utilitylab.focussense.domain.FocusCoreStage
import com.utilitylab.focussense.domain.SessionContext
import com.utilitylab.focussense.domain.SessionTagCodec
import com.utilitylab.focussense.domain.SessionStatus
import com.utilitylab.focussense.data.AppPreferences
import com.utilitylab.focussense.ui.MainViewModel
import com.utilitylab.focussense.ui.components.AdaptiveBannerAd
import com.utilitylab.focussense.ui.components.FocusCoreVisual
import com.utilitylab.focussense.ui.components.CalmHomeOverview
import com.utilitylab.focussense.ui.components.CalmHomeAction
import com.utilitylab.focussense.ui.components.homeOverviewData
import com.utilitylab.focussense.ui.components.FocusTrendChart
import com.utilitylab.focussense.ui.components.NeonCard
import com.utilitylab.focussense.ui.components.NeonOutlineButton
import com.utilitylab.focussense.ui.components.NeonSectionHeader
import com.utilitylab.focussense.ui.components.PermissionAwareStartButton
import com.utilitylab.focussense.ui.components.SessionSetupDialog
import com.utilitylab.focussense.ui.theme.FocuSenseCyan
import com.utilitylab.focussense.ui.theme.FocuSenseDanger
import com.utilitylab.focussense.ui.theme.FocuSenseGreen
import com.utilitylab.focussense.ui.theme.FocuSensePurple
import com.utilitylab.focussense.ui.theme.FocuSenseText
import com.utilitylab.focussense.ui.theme.FocuSenseTextMuted

@Composable
fun HomeScreen(vm: MainViewModel, prefs: AppPreferences, openSession: () -> Unit) {
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val historyAvailability by vm.historyReadAvailability.collectAsStateWithLifecycle()
    val boundProgress by vm.gamificationProgress.collectAsStateWithLifecycle()
    val progress = boundProgress?.takeIf { it.preferences == prefs }?.progress
    val monetization by vm.monetization.collectAsStateWithLifecycle()
    val active by vm.activeSessionId.collectAsStateWithLifecycle()
    val admissionBusy by vm.sessionAdmissionBusy.collectAsStateWithLifecycle()
    val error by vm.sessionError.collectAsStateWithLifecycle()
    val localContext = LocalContext.current
    var showSessionSetup by remember { mutableStateOf(false) }

    val completed = remember(sessions) {
        sessions
            .filter { it.endedAt != null }
            .sortedByDescending { it.startedAt }
    }
    val recent = completed.take(7)
    val overview = remember(completed) { homeOverviewData(completed) }
    val latest = completed.firstOrNull()
    val recentTags = remember(sessions) {
        sessions
            .flatMap { SessionTagCodec.decode(it.tagsCsv) }
            .distinctBy { it.lowercase() }
            .take(8)
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        error?.let { message ->
            NeonCard(
                modifier = Modifier.fillMaxWidth(),
                accent = FocuSenseDanger
            ) {
                Text(
                    "Sessione non avviata",
                    style = MaterialTheme.typography.titleMedium,
                    color = FocuSenseText
                )
                Text(message, color = FocuSenseTextMuted)
                NeonOutlineButton(
                    text = "Chiudi",
                    accent = FocuSenseDanger,
                    onClick = vm::clearSessionError
                )
            }
        }

        CalmHomeOverview(
            overview = overview,
            historyAvailable = historyAvailability.hasEmission,
            historyCurrent = historyAvailability.isCurrent,
            active = active != null,
            defaultMinutes = prefs.defaultSessionMinutes,
            strictnessLabel = prefs.defaultStrictness.label,
            onSelectMinutes = vm::setSessionMinutes
        ) {
            if (active != null) {
                CalmHomeAction(
                    text = "Torna alla sessione",
                    onClick = openSession,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                PermissionAwareStartButton(
                    enabled = !admissionBusy,
                    label = if (admissionBusy) "Preparazione sessione…" else "Avvia Focus Core",
                    modifier = Modifier.fillMaxWidth(),
                    calmStyle = true
                ) {
                    if (!admissionBusy) showSessionSetup = true
                }
            }
        }

        latest?.takeIf { historyAvailability.hasEmission }?.let { session ->
            val stage = FocusCoreStage.fromKey(session.coreStageKey)
            val status = SessionStatus.fromKey(session.sessionStatusKey)
            if (stage != FocusCoreStage.NONE) {
                NeonCard(
                    modifier = Modifier.fillMaxWidth(),
                    accent = if (status == SessionStatus.COMPLETED) {
                        FocuSenseGreen
                    } else {
                        FocuSensePurple
                    }
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            NeonSectionHeader(
                                title = "Ultimo Focus Core",
                                subtitle = stage.label
                            )
                            Text(
                                "${session.growthPoints} crescita · ${session.actualDurationSeconds / 60} min",
                                color = FocuSenseTextMuted
                            )
                        }
                        FocusCoreVisual(
                            stage = stage,
                            integrity = session.integrityScore ?: 0
                        )
                    }
                }
            }
        }

        if (historyAvailability.hasEmission && progress != null) NeonCard(
            modifier = Modifier.fillMaxWidth(),
            accent = FocuSenseGreen
        ) {
            NeonSectionHeader(
                title = "Sanctuary",
                subtitle = progress?.let { "${it.totalCores} Core · livello ${it.level.level}" }
            )
            Text(
                "Ogni sessione completata lascia un Core permanente. Più proteggi il focus, più raro sarà il risultato.",
                color = FocuSenseTextMuted
            )
        }

        if (historyAvailability.hasEmission && completed.isNotEmpty()) {
            NeonCard(
                modifier = Modifier.fillMaxWidth(),
                accent = FocuSensePurple
            ) {
                NeonSectionHeader(
                    title = "Andamento",
                    subtitle = "Ultime ${recent.size} sessioni"
                )
                FocusTrendChart(
                    sessions = recent.reversed(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                )
            }
        }

        AdaptiveBannerAd(
            enabled = monetization.adsEnabled,
            canLoad = vm::canRequestAdsNow,
            modifier = Modifier.fillMaxWidth()
        )

        if (monetization.isVerifiedFree) {
            Text(
                "La sessione di focus non contiene pubblicità.",
                style = MaterialTheme.typography.bodySmall,
                color = FocuSenseTextMuted
            )
        }

        Spacer(Modifier.height(12.dp))
    }

    if (showSessionSetup) {
        SessionSetupDialog(
            defaultMinutes = prefs.defaultSessionMinutes,
            defaultStrictness = prefs.defaultStrictness,
            defaultContext = SessionContext.WORK,
            recentTags = recentTags,
            onDismiss = { showSessionSetup = false },
            onStart = { minutes, sessionContext, tags, strictness ->
                showSessionSetup = false
                vm.setDefaultStrictness(strictness)
                vm.startSession(
                    context = localContext,
                    minutes = minutes,
                    sessionContext = sessionContext,
                    tags = tags,
                    strictness = strictness
                ) {
                    openSession()
                }
            }
        )
    }
}
