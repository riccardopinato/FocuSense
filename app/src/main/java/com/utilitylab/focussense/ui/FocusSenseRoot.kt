package com.utilitylab.focussense.ui

import android.app.Activity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.utilitylab.focussense.R
import com.utilitylab.focussense.domain.HistoryReadAvailability
import com.utilitylab.focussense.data.AppPreferences
import com.utilitylab.focussense.domain.PreferenceSnapshot
import com.utilitylab.focussense.domain.PreferenceStatus
import com.utilitylab.focussense.ui.components.FocuSenseBackdrop
import com.utilitylab.focussense.ui.screens.AnalyticsScreen
import com.utilitylab.focussense.ui.screens.BestConditionsScreen
import com.utilitylab.focussense.ui.screens.HistoryScreen
import com.utilitylab.focussense.ui.screens.HomeScreen
import com.utilitylab.focussense.ui.screens.OnboardingScreen
import com.utilitylab.focussense.ui.screens.ProfileScreen
import com.utilitylab.focussense.ui.screens.SanctuaryScreen
import com.utilitylab.focussense.ui.screens.SessionScreen
import com.utilitylab.focussense.ui.theme.FocuSenseCardBottom
import com.utilitylab.focussense.ui.theme.FocuSenseCyan
import com.utilitylab.focussense.ui.theme.FocuSenseOutline
import com.utilitylab.focussense.ui.theme.FocuSenseTextMuted

private data class Tab(
    val route: String,
    val label: String,
    @DrawableRes val iconRes: Int
)

@Composable
fun FocusSenseRoot(vm: MainViewModel = viewModel()) {
    val snapshot by vm.preferences.collectAsStateWithLifecycle()
    val preferenceWriteError by vm.preferenceWriteError.collectAsStateWithLifecycle()
    val monetization by vm.monetization.collectAsStateWithLifecycle()
    val activeSessionId by vm.activeSessionId.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? Activity
    LaunchedEffect(activity, monetization.mayRequestConsent, activeSessionId, snapshot.currentValue?.onboardingComplete) {
        if (activity != null && activeSessionId == null && snapshot.currentValue?.onboardingComplete == true && monetization.mayRequestConsent) vm.refreshConsent(activity)
    }

    // Keep history's shared source subscribed while the main UI is visible,
    // including before a genuine first emission permits data-dependent screens.
    vm.sessions.collectAsStateWithLifecycle()
    val historyAvailability by vm.historyReadAvailability.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route

    // Also reachable before onboarding completes; never turn a failed write
    // into an apparent successful navigation or unrelated session failure.
    if (preferenceWriteError && activeSessionId == null && route != "session") {
        AlertDialog(
            onDismissRequest = vm::dismissPreferenceWriteError,
            title = { Text("Salvataggio non confermato") },
            text = { Text("Impossibile confermare le modifiche alle preferenze. Verifica le impostazioni e riprova.") },
            confirmButton = {
                TextButton(onClick = vm::dismissPreferenceWriteError) { Text("Chiudi") }
            }
        )
    }


    LaunchedEffect(activeSessionId, route) {
        if (activeSessionId != null && route != "session") {
            nav.navigate("session") {
                launchSingleTop = true
            }
        }
    }

    val tabs = listOf(
        Tab("home", "Home", R.drawable.ic_nav_home),
        Tab("analytics", "Analisi", R.drawable.ic_nav_analytics),
        Tab("sanctuary", "Sanctuary", R.drawable.ic_nav_progress),
        Tab("history", "Storico", R.drawable.ic_nav_history),
        Tab("profile", "Profilo", R.drawable.ic_nav_profile)
    )

    FocuSenseBackdrop {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = FocuSenseTextMuted,
            topBar = {
                // Keep active focus sessions unobstructed. On the result screen
                // the same retry action is available if history is unavailable.
                if (!historyAvailability.isCurrent && (route != "session" || activeSessionId == null)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                            )
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            when (historyAvailability) {
                                HistoryReadAvailability.UNAVAILABLE -> "Storico non disponibile. Nessun dato confermato."
                                HistoryReadAvailability.STALE -> "Storico non aggiornato. Ultima lettura disponibile, dati forse incompleti."
                                HistoryReadAvailability.REFRESHING -> "Aggiornamento storico. I dati mostrati risalgono all'ultima lettura."
                                else -> "Lettura dello storico…"
                            },
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        if (historyAvailability.failed) {
                            TextButton(onClick = vm::retryHistoryRead) {
                                Text("Riprova", color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }
            },
            bottomBar = {
                if (route != "session" && activeSessionId == null && snapshot.currentValue?.onboardingComplete == true) {
                    FocuSenseBottomBar(
                        tabs = tabs,
                        selectedRoute = route,
                        onSelect = { target ->
                            nav.navigate(target) {
                                popUpTo(nav.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
            }
        ) { padding ->
            NavHost(
                navController = nav,
                startDestination = "home",
                modifier = Modifier.padding(padding)
            ) {
                composable("home") {
                    PreferenceDestination(snapshot, vm) { prefs ->
                        HomeScreen(vm, prefs) { nav.navigate("session") }
                    }
                }
                composable("analytics") {
                    PreferenceDestination(snapshot, vm) {
                        if (historyAvailability.hasEmission) {
                            AnalyticsScreen(vm = vm, onOpenBestConditions = { nav.navigate("best_conditions") })
                        } else HistoryReadPlaceholder(historyAvailability)
                    }
                }
                composable("sanctuary") {
                    PreferenceDestination(snapshot, vm) { prefs ->
                        if (historyAvailability.hasEmission) SanctuaryScreen(vm, prefs)
                        else HistoryReadPlaceholder(historyAvailability)
                    }
                }
                composable("history") {
                    PreferenceDestination(snapshot, vm) { HistoryScreen(vm) }
                }
                composable("profile") {
                    PreferenceDestination(snapshot, vm) { prefs -> ProfileScreen(vm, prefs) }
                }
                composable("best_conditions") {
                    PreferenceDestination(snapshot, vm) {
                        if (historyAvailability.hasEmission) BestConditionsScreen(vm)
                        else HistoryReadPlaceholder(historyAvailability)
                    }
                }
                composable("session") {
                    SessionScreen(vm, activeSessionId) {
                        nav.popBackStack()
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferenceDestination(
    snapshot: PreferenceSnapshot<AppPreferences>,
    vm: MainViewModel,
    content: @Composable (AppPreferences) -> Unit
) {
    val prefs = snapshot.currentValue
    val monetization by vm.monetization.collectAsStateWithLifecycle()
    when {
        prefs == null -> Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text("Preferenze non disponibili", color = MaterialTheme.colorScheme.onSurface)
            Text(
                when {
                    snapshot.corrupted -> "Lettura non riuscita. I dati non sono stati cancellati."
                    snapshot.value != null -> "Ultima lettura non aggiornata. Le impostazioni e le nuove sessioni sono sospese."
                    snapshot.status == PreferenceStatus.LOADING -> "Lettura delle impostazioni in corso…"
                    snapshot.retryAfterMs != null -> "Nuovo tentativo di lettura in corso…"
                    else -> "Verifica le impostazioni e riprova."
                }, color = MaterialTheme.colorScheme.onSurface
            )
            if (snapshot.failed) TextButton(onClick = vm::retryPreferenceRead) { Text("Riprova") }
            if (monetization.premium) Text("Pro mantenuto; verifica Play disponibile.")
            if (monetization.persistenceWarning) Text("Salvataggio locale del piano non confermato.")
            TextButton(onClick = vm::restorePurchases) { Text("Ripristina acquisti") }
        }
        !prefs.onboardingComplete -> OnboardingScreen(onDone = vm::completeOnboarding)
        else -> content(prefs)
    }
}

@Composable
private fun HistoryReadPlaceholder(availability: HistoryReadAvailability) {
    Column(Modifier.fillMaxWidth().padding(18.dp)) {
        Text(
            if (availability.failed) "Riepilogo non disponibile. Riprova a leggere lo storico."
            else "Lettura dello storico in corso…",
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun FocuSenseBottomBar(
    tabs: List<Tab>,
    selectedRoute: String?,
    onSelect: (String) -> Unit
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(FocuSenseCardBottom.copy(alpha = 0.96f))
            .border(
                1.dp,
                FocuSenseOutline.copy(alpha = 0.55f),
                RoundedCornerShape(26.dp)
            )
            .padding(horizontal = 4.dp, vertical = 6.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            tabs.forEach { tab ->
                val selected = selectedRoute == tab.route
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onSelect(tab.route) }
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (selected) {
                                    FocuSenseCyan.copy(alpha = 0.14f)
                                } else {
                                    Color.Transparent
                                }
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Icon(
                            painter = painterResource(tab.iconRes),
                            contentDescription = tab.label,
                            tint = if (selected) {
                                FocuSenseCyan
                            } else {
                                FocuSenseTextMuted
                            }
                        )
                    }
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) {
                            FocuSenseCyan
                        } else {
                            FocuSenseTextMuted
                        }
                    )
                }
            }
        }
    }
}
