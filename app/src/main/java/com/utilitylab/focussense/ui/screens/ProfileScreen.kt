package com.utilitylab.focussense.ui.screens

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.utilitylab.focussense.R
import com.utilitylab.focussense.domain.FocusStrictness
import com.utilitylab.focussense.domain.ProfileMutationCoordinator.Outcome
import com.utilitylab.focussense.monetization.EntitlementTier
import com.utilitylab.focussense.data.AppPreferences
import com.utilitylab.focussense.ui.MainViewModel
import com.utilitylab.focussense.ui.components.CalibrationCard
import com.utilitylab.focussense.ui.components.NeonCard
import com.utilitylab.focussense.ui.components.NeonOutlineButton
import com.utilitylab.focussense.ui.components.NeonPill
import com.utilitylab.focussense.ui.components.NeonPrimaryButton
import com.utilitylab.focussense.ui.components.NeonSectionHeader
import com.utilitylab.focussense.ui.theme.FocuSenseCyan
import com.utilitylab.focussense.ui.theme.FocuSenseGreen
import com.utilitylab.focussense.ui.theme.FocuSensePurple
import com.utilitylab.focussense.ui.theme.FocuSenseText
import com.utilitylab.focussense.ui.theme.FocuSenseTextMuted
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private fun profileMessage(outcome: Outcome): String = when (outcome) {
    Outcome.LINKED -> "Account collegato"
    Outcome.LOCAL_UNLINKED -> "Profilo locale scollegato"
    Outcome.LOCAL_UNLINKED_CREDENTIAL_CLEAR_FAILED -> "Profilo locale scollegato; rimozione dello stato Google non confermata."
    Outcome.SIGN_IN_FAILED -> "Accesso Google non riuscito. Verifica la configurazione e riprova."
    Outcome.SAVE_FAILED -> "Salvataggio del profilo non confermato. Verifica lo stato e riprova."
    Outcome.CLEAR_FAILED -> "Rimozione del profilo locale non confermata. Riprova."
    Outcome.BUSY -> "Operazione profilo già in corso."
}

@Composable
fun ProfileScreen(vm: MainViewModel, prefs: AppPreferences) {
    val profile by vm.personalProfile.collectAsStateWithLifecycle()
    val historyAvailability by vm.historyReadAvailability.collectAsStateWithLifecycle()
    val monetization by vm.monetization.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val message = remember { mutableStateOf<String?>(null) }
    val profileBusy = remember { mutableStateOf(false) }
    val serverClientId = stringResource(R.string.google_server_client_id)

    LaunchedEffect(Unit) { vm.refreshPersonalProfile() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeonSectionHeader(
            title = "Profilo",
            subtitle = "Focus Display, Pro e preferenze"
        )

        NeonCard(
            modifier = Modifier.fillMaxWidth(),
            accent = FocuSenseGreen
        ) {
            NeonSectionHeader(
                title = when (monetization.tier) {
                    EntitlementTier.VERIFIED_PRO, EntitlementTier.CACHED_PRO -> "FocuSense Pro"
                    EntitlementTier.VERIFIED_FREE -> "FocuSense Free"
                    EntitlementTier.UNKNOWN -> "Piano non verificato"
                },
                subtitle = when (monetization.tier) {
                    EntitlementTier.VERIFIED_PRO -> "Pro attivo · nessuna richiesta pubblicitaria"
                    EntitlementTier.CACHED_PRO -> "Ultimo Pro confermato · verifica Play disponibile"
                    EntitlementTier.VERIFIED_FREE -> "Free con banner fuori dalle sessioni di focus"
                    EntitlementTier.UNKNOWN -> "Pubblicità e nuovi acquisti sospesi fino alla verifica"
                }
            )

            if (monetization.premium) {
                Text(
                    if (monetization.tier == EntitlementTier.VERIFIED_PRO) "PRO ATTIVO" else "PRO · VERIFICA IN ATTESA",
                    style = MaterialTheme.typography.titleMedium,
                    color = FocuSenseGreen
                )
            } else if (monetization.isVerifiedFree) {
                Text(
                    "Pro Lifetime${monetization.productPrice?.let { " · $it" } ?: ""}",
                    color = FocuSenseText
                )
                Text(
                    "Rimuove gli annunci e mantiene l'esperienza completamente pulita.",
                    color = FocuSenseTextMuted
                )
                NeonPrimaryButton(
                    text = "Passa a Pro",
                    subtitle = monetization.productPrice ?: "Acquisto una tantum",
                    enabled = monetization.purchaseAllowed,
                    onClick = {
                        if (activity != null) vm.purchasePro(activity)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            NeonOutlineButton(
                text = "Ripristina acquisti",
                onClick = vm::restorePurchases,
                modifier = Modifier.fillMaxWidth()
            )
            if (monetization.persistenceWarning) {
                Text("Verifica Play mantenuta; salvataggio locale del piano non confermato.",
                    style = MaterialTheme.typography.bodySmall, color = FocuSenseTextMuted)
            }

            monetization.message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = FocuSenseTextMuted
                )
            }

            if (monetization.privacyOptionsRequired && activity != null) {
                NeonOutlineButton(
                    text = "Scelte privacy annunci",
                    onClick = { vm.showPrivacyOptions(activity) },
                    modifier = Modifier.fillMaxWidth(),
                    accent = FocuSenseCyan
                )
            }
        }

        NeonCard(
            modifier = Modifier.fillMaxWidth(),
            accent = FocuSenseCyan
        ) {
            NeonSectionHeader(
                title = "Focus Display AMOLED",
                subtitle = "Timer nero minimale durante la sessione"
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Mantieni display focus attivo",
                        color = FocuSenseText
                    )
                    Text(
                        "Luminosità molto bassa, timer e barra pastello. Puoi sempre spegnere manualmente lo schermo senza penalità.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FocuSenseTextMuted
                    )
                }
                Switch(
                    checked = prefs.focusDisplayEnabled,
                    onCheckedChange = vm::setFocusDisplayEnabled
                )
            }
        }

        NeonCard(
            modifier = Modifier.fillMaxWidth(),
            accent = FocuSensePurple
        ) {
            NeonSectionHeader(
                title = "Disciplina predefinita",
                subtitle = "Quanto movimento tollerare prima di ridurre l'Integrity"
            )
            FocusStrictness.entries.forEach { mode ->
                NeonPill(
                    text = when (mode) {
                        FocusStrictness.RELAXED -> "Relaxed · 15%"
                        FocusStrictness.STANDARD -> "Standard · 8%"
                        FocusStrictness.STRICT -> "Strict · 3%"
                    },
                    selected = prefs.defaultStrictness == mode,
                    onClick = { vm.setDefaultStrictness(mode) },
                    modifier = Modifier.fillMaxWidth(),
                    accent = FocuSensePurple
                )
            }
        }

        if (historyAvailability.hasEmission) CalibrationCard(profile)

        NeonCard(
            modifier = Modifier.fillMaxWidth(),
            accent = FocuSenseCyan
        ) {
            if (prefs.signedIn) {
                Text(
                    prefs.googleDisplayName.ifBlank { "Account Google" },
                    style = MaterialTheme.typography.titleLarge,
                    color = FocuSenseText
                )
                Text(prefs.googleEmail, color = FocuSenseTextMuted)
                NeonOutlineButton(
                    text = "Esci dall'account",
                    enabled = !profileBusy.value,
                    onClick = {
                        if (activity != null && !profileBusy.value) {
                            profileBusy.value = true
                            message.value = null
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    message.value = profileMessage(
                                        vm.unlinkGoogleProfile(activity)
                                    )
                                } finally {
                                    profileBusy.value = false
                                }
                            }
                        }
                    }
                )
            } else {
                NeonSectionHeader(
                    title = "Account Google",
                    subtitle = "Opzionale"
                )
                Text(
                    "Associa il profilo all'app. Il valore principale di FocuSense resta local-first e non richiede login.",
                    color = FocuSenseTextMuted
                )
                NeonPrimaryButton(
                    text = "Accedi con Google",
                    enabled = !profileBusy.value,
                    onClick = {
                        if (activity != null && !profileBusy.value) {
                            profileBusy.value = true
                            message.value = null
                            scope.launch {
                                try {
                                    message.value = profileMessage(
                                        vm.linkGoogleProfile(activity, serverClientId)
                                    )
                                } finally {
                                    profileBusy.value = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            message.value?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = FocuSenseGreen
                )
            }
        }

        NeonCard(
            modifier = Modifier.fillMaxWidth(),
            accent = FocuSenseGreen
        ) {
            NeonSectionHeader(
                title = "Opzione avanzata · micro-break",
                subtitle = "Promemoria ergonomico, non misurazione corporea"
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Ogni ${prefs.postureReminderMinutes} min",
                    color = FocuSenseTextMuted
                )
                Switch(
                    checked = prefs.postureReminderEnabled,
                    onCheckedChange = vm::setPostureReminderEnabled
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(20, 30, 45).forEach { minutes ->
                    NeonPill(
                        text = "$minutes min",
                        selected = prefs.postureReminderMinutes == minutes,
                        onClick = { vm.setPostureReminderMinutes(minutes) },
                        modifier = Modifier.weight(1f),
                        accent = FocuSenseGreen
                    )
                }
            }
        }

        NeonCard(
            modifier = Modifier.fillMaxWidth(),
            accent = FocuSensePurple
        ) {
            NeonSectionHeader(title = "Privacy e limiti")
            Text(
                "FocuSense elabora localmente i campioni audio per stimare il livello dBFS, senza conservare registrazioni audio. Anche luce e movimento sono analizzati sul dispositivo.",
                color = FocuSenseTextMuted
            )
            Text(
                "Android può includere i dati dei sensori, le sessioni e le preferenze salvati nel backup cloud o nel trasferimento tra dispositivi, quando abilitati.",
                color = FocuSenseTextMuted
            )
            Text(
                "Annunci AdMob, consenso (UMP), acquisti Google Play e accesso Google facoltativo usano servizi separati dal monitoraggio locale, quando disponibili.",
                color = FocuSenseTextMuted
            )
            Text(
                "Spegnere lo schermo durante il focus non riduce l'Integrity. Le uscite dall'app vengono considerate solo quando il display è attivo.",
                color = FocuSenseTextMuted
            )
            Text(
                "FocuSense non è un dispositivo medico né un fonometro certificato.",
                color = FocuSenseTextMuted
            )
        }
    }
}
