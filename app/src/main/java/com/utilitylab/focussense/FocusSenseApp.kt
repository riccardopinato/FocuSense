package com.utilitylab.focussense

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.utilitylab.focussense.data.FocusRepository
import com.utilitylab.focussense.data.UserPreferences
import com.utilitylab.focussense.data.local.AppDatabase
import com.utilitylab.focussense.domain.PreferenceReadRecovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.utilitylab.focussense.monetization.MonetizationManager
import com.utilitylab.focussense.service.SensorStateBus

class FocusSenseApp : Application(), DefaultLifecycleObserver {
    val database: AppDatabase by lazy { AppDatabase.create(this) }
    val repository: FocusRepository by lazy { FocusRepository(database) }
    val preferences: UserPreferences by lazy { UserPreferences(this) }
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preferenceRecovery by lazy { PreferenceReadRecovery(applicationScope, preferences.state) }
    val preferenceSnapshot get() = preferenceRecovery.snapshot
    fun retryPreferenceRead() = preferenceRecovery.retry()
    val monetization: MonetizationManager by lazy { MonetizationManager(this, preferences, preferenceSnapshot) }

    override fun onCreate() {
        super<Application>.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        monetization
    }

    override fun onStart(owner: LifecycleOwner) {
        SensorStateBus.setAppForeground(true)
        monetization.onForeground()
    }

    override fun onStop(owner: LifecycleOwner) {
        SensorStateBus.setAppForeground(false)
    }
}
