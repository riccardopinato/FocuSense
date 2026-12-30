package com.utilitylab.focussense.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.utilitylab.focussense.data.local.FocusSessionEntity

internal data class HomeOverviewData(
    val hasEndedSessions: Boolean,
    val recentScore: Int?,
    val environment: Int?,
    val integrity: Int?,
    val latestRating: Int?,
    val pickupCount: Int?,
    val lastRatedSessionRating: Int?
)

// Same seven ended sessions as the existing dashboard. Missing values are not
// zeroes; the personal rating remains distinct from environmental/integrity scores.
internal fun homeOverviewData(endedNewestFirst: List<FocusSessionEntity>): HomeOverviewData {
    val latest = endedNewestFirst.firstOrNull()
    val scores = endedNewestFirst.take(7).mapNotNull { it.focusScore?.takeIf { score -> score in 0..100 } }
    val lastRating = endedNewestFirst.firstNotNullOfOrNull {
        it.selfFocusRating?.takeIf { rating -> rating in 1..5 }
    }
    return HomeOverviewData(
        hasEndedSessions = latest != null,
        recentScore = scores.takeIf { it.isNotEmpty() }?.average()?.toInt(),
        environment = latest?.environmentScore?.takeIf { it in 0..100 },
        integrity = latest?.integrityScore?.takeIf { it in 0..100 },
        latestRating = latest?.selfFocusRating?.takeIf { it in 1..5 },
        pickupCount = latest?.pickupCount?.takeIf { it >= 0 },
        lastRatedSessionRating = lastRating
    )
}

private val CalmTeal = Color(0xFF17483F)

private data class CalmPalette(
    val panel: Color,
    val card: Color,
    val text: Color,
    val muted: Color,
    val outline: Color,
    val selected: Color,
    val peach: Color,
    val sage: Color
)

@Composable
private fun calmPalette(): CalmPalette =
    if (isSystemInDarkTheme()) {
        CalmPalette(
            Color(0xFF162720), Color(0xFF243A32),
            Color(0xFFE9F4EB), Color(0xFFC0D5C9),
            Color(0xFF68877A), Color(0xFF35564A),
            Color(0xFF8A6556), Color(0xFF93B09A)
        )
    } else {
        CalmPalette(
            Color(0xFFF9F5EC), Color(0xFFFFFCF6),
            Color(0xFF1E3930), Color(0xFF4A6258),
            Color(0xFFB8C6B9), Color(0xFFDCE8D9),
            Color(0xFFF1CFB9), Color(0xFF88A891)
        )
    }

@Composable
internal fun CalmHomeAction(
    text: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val dark = isSystemInDarkTheme()
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (dark) Color(0xFFB8D7C6) else CalmTeal,
            contentColor = if (dark) Color(0xFF16382D) else Color.White,
            disabledContainerColor = if (dark) Color(0xFF30483F) else Color(0xFFD9E2D6),
            disabledContentColor = if (dark) Color(0xFFC0D5C9) else Color(0xFF4A6258)
        )
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun CalmHomeOverview(
    overview: HomeOverviewData,
    historyAvailable: Boolean = true,
    historyCurrent: Boolean = true,
    active: Boolean,
    defaultMinutes: Int,
    strictnessLabel: String,
    onSelectMinutes: (Int) -> Unit,
    startAction: @Composable () -> Unit
) {
    val p = calmPalette()
    val shape = RoundedCornerShape(26.dp)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(p.panel)
            .border(1.dp, p.outline, shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("FocuSense", style = MaterialTheme.typography.headlineLarge, color = p.text)
            Text(
                "Lascia in pace il telefono. Scopri quando lavori meglio.",
                style = MaterialTheme.typography.bodyMedium, color = p.muted
            )
        }

        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Decorative, not an earned Focus Core or a sensor reading.
            Canvas(Modifier.size(92.dp)) {
                drawCircle(p.peach.copy(alpha = .46f), radius = size.minDimension * .48f)
                drawCircle(p.sage.copy(alpha = .60f), radius = size.minDimension * .36f)
                drawCircle(p.peach, radius = size.minDimension * .24f)
                drawCircle(p.sage, radius = size.minDimension * .13f)
            }
            Text(
                if (!historyAvailable) "Riepilogo non disponibile"
                else if (!overview.hasEndedSessions && !historyCurrent) "Ultimo riepilogo disponibile"
                else if (!overview.hasEndedSessions) "Pronto a iniziare"
                else if (overview.recentScore == null) "Riepilogo non disponibile"
                else "Session Score recente",
                style = MaterialTheme.typography.titleMedium,
                color = p.text,
                textAlign = TextAlign.Center
            )
            overview.recentScore?.takeIf { historyAvailable }?.let {
                Text("$it/100", style = MaterialTheme.typography.displaySmall, color = p.text)
            }
            Text(
                when {
                    !historyAvailable -> "In attesa di uno storico confermato."
                    !overview.hasEndedSessions && !historyCurrent -> "L'ultima lettura non mostrava sessioni concluse."
                    !overview.hasEndedSessions -> "Crea il tuo primo Focus Core"
                    overview.recentScore == null -> "Nessun punteggio registrato nelle sessioni recenti."
                    else -> "Media disponibile delle ultime 7 sessioni"
                },
                style = MaterialTheme.typography.bodySmall, color = p.muted,
                textAlign = TextAlign.Center
            )
        }

        Text(
            if (active) "Focus in corso" else "Nuova sessione",
            style = MaterialTheme.typography.titleMedium, color = p.text
        )
        Text(
            if (active) "Prossima sessione: $defaultMinutes min · $strictnessLabel"
            else "$defaultMinutes min · $strictnessLabel",
            color = p.muted
        )
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val horizontal = maxWidth >= 260.dp && LocalDensity.current.fontScale <= 1.3f
            if (horizontal) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(25, 50, 90).forEach {
                        CalmDuration(it, defaultMinutes == it, p, Modifier.weight(1f)) { onSelectMinutes(it) }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(25, 50, 90).forEach {
                        CalmDuration(it, defaultMinutes == it, p, Modifier.fillMaxWidth()) { onSelectMinutes(it) }
                    }
                }
            }
        }
        startAction()

        if (historyAvailable && overview.hasEndedSessions) {
            Text("Ultima sessione", style = MaterialTheme.typography.titleMedium, color = p.text)
            val metrics = listOf(
                "Ambiente" to (overview.environment?.let { "$it/100" } ?: "—"),
                "Integrità" to (overview.integrity?.let { "$it%" } ?: "—"),
                "Valutazione" to (overview.latestRating?.let { "$it/5" } ?: "—")
            )
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val horizontal = maxWidth >= 276.dp && LocalDensity.current.fontScale <= 1.15f
                if (horizontal) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        metrics.forEach { (title, value) ->
                            CalmMetric(title, value, p, Modifier.weight(1f))
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        metrics.forEach { (title, value) ->
                            CalmMetric(title, value, p, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            overview.pickupCount?.let {
                Text("Pickup: $it", style = MaterialTheme.typography.bodySmall, color = p.muted)
            }
            if (overview.latestRating == null) {
                overview.lastRatedSessionRating?.let {
                    Text("Sessione più recente con valutazione: $it/5", style = MaterialTheme.typography.bodySmall, color = p.muted)
                }
            }
        }
    }
}

@Composable
private fun CalmDuration(
    minutes: Int,
    selected: Boolean,
    p: CalmPalette,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .clip(shape)
            .background(if (selected) p.selected else p.card)
            .border(1.dp, p.outline, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text("$minutes min", style = MaterialTheme.typography.labelLarge, color = p.text, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CalmMetric(title: String, value: String, p: CalmPalette, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(p.card)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = p.muted)
        Text(value, style = MaterialTheme.typography.titleLarge, color = p.text)
    }
}
