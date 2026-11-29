package com.lucas.tickhub.ui
import com.lucas.tickhub.di.AppGraph

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lucas.tickhub.data.RuleStatus
import com.lucas.tickhub.data.RuleType
import com.lucas.tickhub.domain.RuleEngine
import com.lucas.tickhub.util.AppLogger
import com.lucas.tickhub.util.L10n
import java.time.LocalDateTime
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** App settings, startup maintenance (timezone/alarms/catch-up) and holidays. */
class SettingsViewModel(app: Application) : AndroidViewModel(app) {

    private val c = AppGraph.get(app)

    val showExecutionStatusFlow: StateFlow<Boolean> get() = c.showExecutionStatusFlow
    val runTrackingFlow: StateFlow<Boolean> get() = c.runTrackingFlow
    val hapticsFlow: StateFlow<Boolean> get() = c.hapticsFlow
    val holidayEnabledFlow: StateFlow<Boolean> get() = c.holidayEnabledFlow
    val debugLogFlow: StateFlow<Boolean> get() = c.debugLogFlow
    // SettingsScreen also shows theme switch and logout (shared state via container).
    val themeMode: StateFlow<Int> get() = c.themeMode

    fun cycleTheme() = c.cycleTheme()

    fun logout() = c.logout()

    fun setShowExecutionStatus(enabled: Boolean) {
        viewModelScope.launch { c.repository.setShowExecutionStatus(enabled) }
    }

    fun setRunTrackingEnabled(enabled: Boolean) {
        viewModelScope.launch { c.repository.setRunTrackingEnabled(enabled) }
    }

    fun setDebugLogEnabled(enabled: Boolean) {
        viewModelScope.launch { c.repository.setDebugLogEnabled(enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch { c.repository.setHapticsEnabled(enabled) }
    }

    fun setLanguage(lang: L10n.Lang) = c.setLanguage(lang)

    /** China-only statutory calendar opt-in. Turning it on immediately fetches
     *  current + next year data (cached thereafter); turning off stops refreshes
     *  and disables LEGAL_* rules so cached data can no longer drive check-ins. */
    fun setHolidayEnabled(enabled: Boolean) {
        viewModelScope.launch {
            c.repository.setHolidayEnabled(enabled)
            if (enabled) {
                // 打开开关只拉数据，不自动恢复规则：是否启用由用户手动决定。
                refreshHolidays()
            } else {
                // 关闭后 LEGAL_* 规则仍会按缓存假日数据执行，必须一并停用并撤闹钟。
                val legalRules = c.repository.getRulesOnce().filter {
                    it.status == RuleStatus.ENABLED &&
                        (it.type == RuleType.LEGAL_HOLIDAY || it.type == RuleType.LEGAL_WORKDAY)
                }
                for (rule in legalRules) {
                    // 原子补丁：只改当前仍 ENABLED 的 LEGAL_* 规则，不覆盖并发改动。
                    val updated = c.repository.updateRuleFields(rule.id) { cur ->
                        if (cur.status == RuleStatus.ENABLED &&
                            (cur.type == RuleType.LEGAL_HOLIDAY || cur.type == RuleType.LEGAL_WORKDAY)
                        ) cur.copy(
                            status = RuleStatus.DISABLED,
                            retryAt = null,
                            retryPlannedAt = null,
                            retryFailedWfIds = emptyList()
                        ) else cur
                    }
                    if (updated != null) c.alarmScheduler.cancel(rule.id)
                }
            }
        }
    }

    /**
     * After holiday data arrives, recompute LEGAL_HOLIDAY/LEGAL_WORKDAY rules
     * that may still be parked on a 30-day probe slot. Field-level patch keeps
     * any concurrent retry state intact. No-op for other rule types.
     */
    private suspend fun resyncHolidayRulesInternal() {
        val now = java.time.LocalDateTime.now()
        val nowMillis = System.currentTimeMillis()
        val holidayRules = c.repository.getRulesOnce().filter {
            RuleEngine.shouldResyncHolidayRule(
                it.type, it.status == RuleStatus.ENABLED, it.retryAt, nowMillis
            )
        }
        if (holidayRules.isEmpty()) return
        AppLogger.i("Holiday", "resync ${holidayRules.size} holiday rule(s) after data refresh")
        for (rule in holidayRules) {
            val (next, effective) = c.repository.computeNextFire(rule, now)
            if (next == null || effective == null) {
                c.alarmScheduler.cancel(rule.id)
                continue
            }
            val updated = c.repository.updateRuleFields(rule.id) { cur ->
                cur.copy(nextFireAt = RuleEngine.toEpochMillis(next), effectiveFireAt = effective)
            } ?: continue
            c.alarmScheduler.scheduleWithSlot(updated, effective, updated.nextFireAt!!)
        }
    }

    /** Force-refresh holiday data from GitHub (settings toggle = explicit update).
     *  Bypasses the "already fetched" cache so toggling off/on really updates. */
    fun refreshHolidays() {
        viewModelScope.launch {
            val result = com.lucas.tickhub.repository.HolidayCalendar.refresh(getApplication(), force = true)
            AppLogger.i("Holiday", "manual refresh result=${result.ok} years=${result.years}")
            // Only mark the year as fetched when NEXT year's data actually arrived;
            // otherwise the Dec-17 auto pull would be suppressed forever.
            val nextYear = java.time.LocalDate.now().year + 1
            if (result.years.contains(nextYear)) c.repository.setHolidayAnnualFetchYear(java.time.LocalDate.now().year)
            // P1: data just arrived — recompute holiday rules still parked on a
            // 30-day probe slot, otherwise the next real holiday is silently
            // skipped for up to 30 days even though the user saw "updated".
            // Any year arriving (current OR next) is useful: near year-end the
            // current year is bundled/cached and only next year is newly fetched.
            if (result.years.isNotEmpty()) {
                resyncHolidayRulesInternal()
            }
            // Always notify on a manual toggle so the user gets a definite answer:
            // 0 = new data fetched, 1 = already current, 2 = failed.
            // force=true always hits the network, so "already current" (outcome 1)
            // cannot happen here: either we fetched the current year (0) or the
            // request failed (2).
            val outcome = if (result.years.isNotEmpty()) 0 else 2
            com.lucas.tickhub.util.NotificationHelper.notifyHolidayRefresh(getApplication(), outcome, manual = true, years = result.years)
        }
    }

    /** Auto-pull next-year holiday data on/after Dec-17 only; posts a result
     *  notification. Outside that window use the settings toggle to pull manually. */
    fun maybeAnnualHolidayRefresh() {
        viewModelScope.launch {
            if (!c.repository.holidayEnabledOnce()) return@launch
            val today = java.time.LocalDate.now()
            val nextYear = today.year + 1
            val nextData = com.lucas.tickhub.repository.HolidayCalendar.load(getApplication(), nextYear)
            val alreadyFetched = c.repository.holidayAnnualFetchYearOnce() >= today.year
            val inWindow = today.monthValue == 12 && today.dayOfMonth >= 17
            // Primary window: Dec-17 onward. Keep the bounded Jan catch-up fallback
            // (if we never got next-year data) — users may not open the app in late
            // December. Outside these windows, no auto pull; the settings toggle
            // still works manually and posts its own notification.
            val janFallback = today.monthValue == 1 && !alreadyFetched && nextData.days.isEmpty() &&
                !c.repository.holidayJanFallbackDoneOnce()
            if (!inWindow && !janFallback) return@launch
            if (alreadyFetched && nextData.days.isNotEmpty()) return@launch
            AppLogger.i("Holiday", "annual refresh for $nextYear (inWindow=$inWindow, dataReady=${nextData.days.isNotEmpty()}, fetched=$alreadyFetched)")
            val result = com.lucas.tickhub.repository.HolidayCalendar.refresh(getApplication())
            if (janFallback) c.repository.markHolidayJanFallbackDone() // one attempt per January
            val nextFetched = result.years.contains(nextYear)
            if (nextFetched) {
                c.repository.setHolidayAnnualFetchYear(today.year)
                resyncHolidayRulesInternal()
            }
            AppLogger.i("Holiday", "annual refresh result=${result.ok} nextFetched=$nextFetched years=${result.years}")
            com.lucas.tickhub.util.NotificationHelper.notifyHolidayRefresh(getApplication(), if (nextFetched) 0 else 2, manual = false, years = result.years)
        }
    }

    /** Serialized startup maintenance: timezone resync -> alarm registration ->
     *  catch-up. Running these in one coroutine avoids stale reads between them. */
    // Serialize startup maintenance: cold start fires from both LaunchedEffect
    // and ON_RESUME. Running two concurrent resync->catchUp passes could race on
    // rule state and duplicate alarms/logs. CAS gate keeps a single pass in flight.
    private val appReadyInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    fun onAppReady() {
        if (!appReadyInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                // A timezone change already runs catch-up with the OLD slots
                // before recomputing; running it again here would duplicate work.
                val timezoneChanged = checkTimezoneAndResyncInternal()
                syncAlarmsInternal()
                if (!timezoneChanged) c.dispatchEngine.catchUpMissed()
                AppLogger.i("App", "startup maintenance done")
            } finally {
                appReadyInFlight.set(false)
            }
        }
    }

    /** Returns true when a timezone change was detected and catch-up has
     *  already been performed for the old slots. */
    private suspend fun checkTimezoneAndResyncInternal(): Boolean {
        val zone = java.time.ZoneId.systemDefault()
        // Include the current UTC offset so DST shifts within the same ZoneId
        // (e.g. America/New_York) are detected too — id alone misses them.
        val offset = zone.rules.getOffset(java.time.Instant.now()).totalSeconds
        val current = "${zone.id}|$offset"
        val saved = c.repository.getSavedTimezone()
        if (saved == null) { c.repository.setSavedTimezone(current); return false }
        if (saved == current) return false
        AppLogger.i("App", "timezone $saved -> $current, catching up old slots BEFORE recomputing")

        // C2: catch up slots missed under the OLD timezone before recomputing,
        // otherwise the old slot is silently overwritten and never made up.
        c.dispatchEngine.catchUpMissed()
        c.repository.setSavedTimezone(current)

        val now = LocalDateTime.now()
        val nowMillis = System.currentTimeMillis()
        val enabled = c.repository.getRulesOnce().filter { it.status == RuleStatus.ENABLED }
        for (rule in enabled) {
            // Same pending-retry guard as holiday resync: scheduleWithSlot here
            // would overwrite an in-flight retry alarm (same PendingIntent key).
            if (rule.retryAt != null && rule.retryAt!! > nowMillis) continue
            val (next, effective) = c.repository.computeNextFire(rule, now)
            if (next == null || effective == null) {
                c.alarmScheduler.cancel(rule.id)
                continue
            }
            // Field-level patch (C3): don't overwrite concurrent retry state.
            val updated = c.repository.updateRuleFields(rule.id) { cur ->
                cur.copy(nextFireAt = RuleEngine.toEpochMillis(next), effectiveFireAt = effective)
            } ?: continue
            c.alarmScheduler.scheduleWithSlot(updated, triggerAt = effective, plannedAt = updated.nextFireAt!!)
        }
        return true
    }

    private suspend fun syncAlarmsInternal() {
        val enabled = c.repository.getRulesOnce().filter { it.status == RuleStatus.ENABLED }
        AppLogger.i("App", "syncAlarms: ${enabled.size} enabled rules")
        val now = System.currentTimeMillis()
        enabled.forEach { rule ->
            val base = rule.nextFireAt ?: return@forEach
            // Restore a pending retry alarm if still in the future — the in-memory
            // alarm is lost on process death; catchUp covers overdue retries.
            if (rule.retryAt != null && rule.retryPlannedAt == base && rule.retryAt > now) {
                c.alarmScheduler.scheduleRetry(rule.id, rule.workflowName, rule.retryAt, base)
                return@forEach
            }
            val trigger = rule.effectiveFireAt ?: base
            c.alarmScheduler.scheduleWithSlot(rule, triggerAt = trigger, plannedAt = base)
        }
    }
}
