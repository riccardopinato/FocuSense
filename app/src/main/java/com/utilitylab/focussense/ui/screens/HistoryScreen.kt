package com.utilitylab.focussense.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.utilitylab.focussense.data.local.FocusSessionEntity
import com.utilitylab.focussense.domain.FocusCoreStage
import com.utilitylab.focussense.domain.SessionContext
import com.utilitylab.focussense.domain.SessionStatus
import com.utilitylab.focussense.domain.SessionTagCodec
import com.utilitylab.focussense.ui.MainViewModel
import com.utilitylab.focussense.ui.components.AdaptiveBannerAd
import com.utilitylab.focussense.ui.components.NeonCard
import com.utilitylab.focussense.ui.components.NeonPill
import com.utilitylab.focussense.ui.components.NeonSectionHeader
import com.utilitylab.focussense.ui.components.SessionDetailDialog
import com.utilitylab.focussense.ui.theme.FocuSenseCyan
import com.utilitylab.focussense.ui.theme.FocuSenseDanger
import com.utilitylab.focussense.ui.theme.FocuSenseGreen
import com.utilitylab.focussense.ui.theme.FocuSensePurple
import com.utilitylab.focussense.ui.theme.FocuSenseText
import com.utilitylab.focussense.ui.theme.FocuSenseTextMuted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HistoryScreen(vm: MainViewModel) {
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val historyAvailability by vm.historyReadAvailability.collectAsStateWithLifecycle()
    val detail by vm.selectedSession.collectAsStateWithLifecycle()
    val detailError by vm.detailError.collectAsStateWithLifecycle()
    val monetization by vm.monetization.collectAsStateWithLifecycle()
    var contextFilter by remember { mutableStateOf<SessionContext?>(null) }
    var tagFilter by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<FocusSessionEntity?>(null) }
    var deleteBusy by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    val deleteScope = rememberCoroutineScope()

    LaunchedEffect(historyAvailability, deleteBusy) {
        if (!historyAvailability.isCurrent && !deleteBusy) {
            // Require a new confirmation after a fresh read. Do not interrupt
            // an already admitted, identity-checked deletion transaction.
            pendingDelete = null
            deleteError = null
        }
    }

    val allTags = remember(sessions) {
        sessions.flatMap { SessionTagCodec.decode(it.tagsCsv) }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
    }

    val filtered = remember(sessions, contextFilter, tagFilter) {
        sessions.filter { session ->
            val contextOk = contextFilter == null ||
                SessionContext.fromKey(session.contextKey) == contextFilter
            val tagOk = tagFilter == null ||
                SessionTagCodec.decode(session.tagsCsv)
                    .any { it.equals(tagFilter, ignoreCase = true) }
            contextOk && tagOk
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        NeonSectionHeader(
            title = "Storico",
            subtitle = when {
                !historyAvailability.hasEmission -> "Nessuna lettura confermata"
                !historyAvailability.isCurrent -> "${sessions.size} sessioni · ultima lettura"
                else -> "${sessions.size} sessioni salvate"
            }
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                NeonPill(
                    text = "Tutti",
                    selected = contextFilter == null,
                    onClick = { contextFilter = null }
                )
            }
            items(SessionContext.entries) { item ->
                NeonPill(
                    text = item.label,
                    selected = contextFilter == item,
                    onClick = { contextFilter = item }
                )
            }
        }

        if (allTags.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    NeonPill(
                        text = "Qualsiasi tag",
                        selected = tagFilter == null,
                        onClick = { tagFilter = null },
                        accent = FocuSenseGreen
                    )
                }
                items(allTags) { tag ->
                    NeonPill(
                        text = "#$tag",
                        selected = tagFilter.equals(tag, ignoreCase = true),
                        onClick = { tagFilter = tag },
                        accent = FocuSenseGreen
                    )
                }
            }
        }

        if (contextFilter != null || tagFilter != null) {
            Text(
                "Azzera filtri",
                modifier = Modifier.clickable {
                    contextFilter = null
                    tagFilter = null
                },
                color = FocuSenseCyan,
                style = MaterialTheme.typography.labelLarge
            )
        }

        AdaptiveBannerAd(
            enabled = monetization.adsEnabled,
            canLoad = vm::canRequestAdsNow,
            modifier = Modifier.fillMaxWidth()
        )

        detailError?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        when {
            !historyAvailability.hasEmission -> Text(
                if (historyAvailability.failed) "Storico non disponibile." else "Lettura dello storico…",
                color = FocuSenseTextMuted
            )
            sessions.isEmpty() -> Text(
                if (historyAvailability.isCurrent) "Nessuna sessione salvata."
                else "L'ultima lettura non mostrava sessioni.",
                color = FocuSenseTextMuted
            )
            filtered.isEmpty() -> Text(
                if (historyAvailability.isCurrent) "Nessuna sessione corrisponde ai filtri."
                else "Nessuna corrispondenza nell'ultima lettura.",
                color = FocuSenseTextMuted
            )
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.id }) { session ->
                    HistoryCard(
                        session = session,
                        canDelete = historyAvailability.isCurrent,
                        onOpen = {
                            if (pendingDelete == null && !deleteBusy) vm.openSessionDetail(session.id)
                        },
                        onDelete = {
                            if (vm.historyReadAvailability.value.isCurrent && session.endedAt != null && pendingDelete == null && !deleteBusy) {
                                pendingDelete = session
                                deleteError = null
                            }
                        }
                    )
                }
            }
        }
    }

    pendingDelete?.let { expected ->
        AlertDialog(
            onDismissRequest = {
                if (!deleteBusy) pendingDelete = null
            },
            title = { Text("Eliminare questa sessione?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("La sessione selezionata e il relativo Focus Core saranno rimossi dallo storico.")
                    Text(Instant.ofEpochMilli(expected.startedAt)
                        .atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")))
                    deleteError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                if (deleteError == null && historyAvailability.isCurrent) {
                    Button(
                        enabled = !deleteBusy,
                        onClick = {
                            if (deleteBusy || deleteError != null || !vm.historyReadAvailability.value.isCurrent) return@Button
                            deleteBusy = true
                            deleteScope.launch {
                                try {
                                    if (vm.deleteCompletedSession(expected)) pendingDelete = null
                                    else deleteError = "Sessione cambiata o non più disponibile. Chiudi e verifica lo storico."
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    deleteError = "Eliminazione non confermata. Chiudi e verifica lo storico."
                                } finally {
                                    deleteBusy = false
                                }
                            }
                        }
                    ) { Text("Elimina") }
                }
            },
            dismissButton = {
                TextButton(enabled = !deleteBusy, onClick = { if (!deleteBusy) pendingDelete = null }) {
                    Text(if (deleteError == null) "Annulla" else "Chiudi")
                }
            }
        )
    }

    // A detail result that arrives while confirming deletion must not cover the modal.
    detail?.takeIf { pendingDelete == null && !deleteBusy }?.let {
        SessionDetailDialog(
            detail = it,
            onDismiss = vm::closeSessionDetail
        )
    }
}

@Composable
private fun HistoryCard(
    session: FocusSessionEntity,
    canDelete: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
    val date = Instant.ofEpochMilli(session.startedAt)
        .atZone(ZoneId.systemDefault())
        .format(formatter)
    val sessionContext = SessionContext.fromKey(session.contextKey)
    val tags = SessionTagCodec.decode(session.tagsCsv)
    val coreStage = FocusCoreStage.fromKey(session.coreStageKey)
    val status = SessionStatus.fromKey(session.sessionStatusKey)

    NeonCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        accent = if ((session.focusScore ?: 0) >= 75) FocuSenseGreen else FocuSenseCyan
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(sessionContext.label, style = MaterialTheme.typography.titleMedium, color = FocuSenseText)
                Text(date, style = MaterialTheme.typography.bodySmall, color = FocuSenseTextMuted)
            }
            Text(
                "${session.focusScore ?: "—"}/100",
                style = MaterialTheme.typography.titleLarge,
                color = FocuSenseCyan
            )
        }

        if (tags.isNotEmpty()) {
            Text(
                tags.joinToString(" · ") { "#$it" },
                style = MaterialTheme.typography.bodySmall,
                color = FocuSenseGreen
            )
        }

        Text(
            "Durata ${session.actualDurationSeconds / 60} min · ${status.name.lowercase()}",
            color = FocuSenseTextMuted
        )

        if (coreStage != FocusCoreStage.NONE) {
            Text(
                "${coreStage.label} · crescita ${session.growthPoints}",
                color = if (coreStage == FocusCoreStage.PRISM) FocuSenseGreen else FocuSensePurple,
                style = MaterialTheme.typography.labelLarge
            )
        }

        val metrics = buildList {
            session.integrityScore?.let { add("Integrity $it%") }
            session.environmentScore?.let { add("Ambiente $it/100") }
            if (session.pickupCount > 0) add("${session.pickupCount} pickup")
            if (session.foregroundBreakCount > 0) add("${session.foregroundBreakCount} uscite")
        }
        if (metrics.isNotEmpty()) {
            Text(metrics.joinToString(" · "), color = FocuSenseTextMuted)
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "Dettagli",
                modifier = Modifier.clickable(onClick = onOpen),
                color = FocuSenseCyan,
                style = MaterialTheme.typography.labelLarge
            )
            if (canDelete && session.endedAt != null) {
                Text(
                    "Elimina",
                    modifier = Modifier.clickable(onClick = onDelete),
                    color = FocuSenseDanger,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
