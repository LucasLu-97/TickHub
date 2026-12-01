package com.luxxcas.tickhub.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.luxxcas.tickhub.di.AppGraph
import com.luxxcas.tickhub.scheduler.StartupMaintenance
import com.luxxcas.tickhub.util.L10n
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** App settings, startup maintenance (timezone/alarms/catch-up) and holidays. */
class SettingsViewModel(app: Application) : AndroidViewModel(app) {

    private val c = AppGraph.get(app)
    // 业务编排已下沉到 StartupMaintenance；这里只保留 UI 状态与薄转发。
    private val maintenance = StartupMaintenance(app)

    val showExecutionStatusFlow: StateFlow<Boolean> get() = c.showExecutionStatusFlow
    val runTrackingFlow: StateFlow<Boolean> get() = c.runTrackingFlow
    val hapticsFlow: StateFlow<Boolean> get() = c.hapticsFlow
    val holidayEnabledFlow: StateFlow<Boolean> get() = c.holidayEnabledFlow
    val debugLogFlow: StateFlow<Boolean> get() = c.debugLogFlow
    // SettingsScreen also shows theme switch and logout (shared state via container).
    val themeMode: StateFlow<Int> get() = c.themeMode

    fun cycleTheme() = c.settings.cycleTheme()

    fun logout() = c.logout()

    fun setShowExecutionStatus(enabled: Boolean) {
        viewModelScope.launch { c.settings.setShowExecutionStatus(enabled) }
    }

    fun setRunTrackingEnabled(enabled: Boolean) {
        viewModelScope.launch { c.settings.setRunTrackingEnabled(enabled) }
    }

    fun setDebugLogEnabled(enabled: Boolean) {
        viewModelScope.launch { c.settings.setDebugLogEnabled(enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch { c.settings.setHapticsEnabled(enabled) }
    }

    fun setLanguage(lang: L10n.Lang) = c.setLanguage(lang)

    /** China-only statutory calendar opt-in: business logic lives in StartupMaintenance. */
    fun setHolidayEnabled(enabled: Boolean) {
        viewModelScope.launch { maintenance.setHolidayEnabled(enabled) }
    }

    fun refreshHolidays() {
        viewModelScope.launch { maintenance.refreshHolidays() }
    }

    fun maybeAnnualHolidayRefresh() {
        viewModelScope.launch { maintenance.maybeAnnualHolidayRefresh() }
    }

    /**
     * Serialized startup maintenance with a 60s throttle: cold start fires from
     * both LaunchedEffect and ON_RESUME, and WorkManager/alarm re-arms must not
     * trigger a full catch-up storm on every quick resume.
     * CAS gate keeps a single pass in flight; elapsedRealtime is monotonic.
     */
    private val appReadyInFlight = AtomicBoolean(false)
    private var lastAppReadyAt = 0L

    fun onAppReady() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAppReadyAt < APP_READY_THROTTLE_MS) return
        // CAS 成功才推进窗口：在途调用（空转）不能延长冷却，否则快速 resume
        // 会把下一次真正需要维护的入口也一起吞掉。
        if (!appReadyInFlight.compareAndSet(false, true)) return
        lastAppReadyAt = now
        viewModelScope.launch {
            try {
                maintenance.onAppReady()
            } finally {
                appReadyInFlight.set(false)
            }
        }
    }

    companion object {
        private const val APP_READY_THROTTLE_MS = 60_000L
    }
}
