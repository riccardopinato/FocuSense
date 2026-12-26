package com.utilitylab.focussense.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.utilitylab.focussense.domain.WeeklyProgress
import com.utilitylab.focussense.ui.theme.FocuSenseCyan
import com.utilitylab.focussense.ui.theme.FocuSenseGreen
import com.utilitylab.focussense.ui.theme.FocuSenseTextMuted
import java.time.format.DateTimeFormatter

@Composable
fun WeeklyGoalsCard(
    weekly: WeeklyProgress,
    modifier: Modifier = Modifier
) {
    NeonCard(
        modifier = modifier,
        accent = if (weekly.complete) FocuSenseGreen else FocuSenseCyan
    ) {
        NeonSectionHeader(
            title = "Obiettivi settimanali",
            subtitle = if (weekly.complete) "Obiettivi raggiunti" else "Riepilogo facoltativo"
        )

        weekly.weekStart?.let { monday ->
            val dateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")
            Text(
                "${monday.format(dateFormat)} – ${monday.plusDays(6).format(dateFormat)}",
                style = MaterialTheme.typography.bodySmall,
                color = FocuSenseTextMuted
            )
        }

        Text(
            "${weekly.validSessions}/${weekly.sessionGoal} sessioni",
            style = MaterialTheme.typography.titleMedium
        )
        NeonProgressBar(weekly.sessionProgress)

        Text(
            "${weekly.validMinutes}/${weekly.minuteGoal} minuti",
            style = MaterialTheme.typography.titleMedium
        )
        NeonProgressBar(weekly.minuteProgress, accent = FocuSenseGreen)

        if (weekly.complete) {
            Text(
                "Obiettivi raggiunti",
                style = MaterialTheme.typography.labelLarge,
                color = FocuSenseGreen
            )
        } else {
            Text(
                if (weekly.validSessions == 0) "Nessuna sessione completata valida questa settimana. Il tuo storico rimane disponibile."
                    else "Contano le sessioni completate di almeno 10 minuti; la settimana riparte il lunedì.",
                style = MaterialTheme.typography.bodySmall,
                color = FocuSenseTextMuted
            )
        }
    }
}
