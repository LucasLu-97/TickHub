package com.luxxcas.tickhub.scheduler

import android.app.Application
import com.luxxcas.tickhub.data.RuleStatus
import com.luxxcas.tickhub.data.RuleType
import com.luxxcas.tickhub.di.AppGraph
import com.luxxcas.tickhub.domain.RuleEngine
import com.luxxcas.tickhub.repository.HolidayCalendar
import com.luxxcas.tickhub.util.AppLogger
import com.luxxcas.tickhub.util.NotificationHelper
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 启动与设置里的业务编排（原 SettingsViewModel 的内部实现）。
 *
 * ViewModel 只负责 UI 状态与薄转发；规则/闹钟/通知/假期的编排集中在这里，
 * 便于冷启动、开机广播等入口复用，也避免多个入口各自拼一份同样的逻辑。
 */
class StartupMaintenance(app: Application) {
    private val c = AppGraph.get(app)
    private val appContext = app

    /** 单次串行启动维护：时区重算 -> 闹钟注册 -> 补跑。 */
    suspend fun onAppReady() {
        // 时区变更已经用旧槽跑过 catchUp，这里不要重复跑。
        val timezoneChanged = checkTimezoneAndResync()
        syncAlarms()
        if (!timezoneChanged) c.dispatchEngine.catchUpMissed()
        AppLogger.i("App", "startup maintenance done")
    }

    /** China-only 法定假日开关：开则拉数据，关则停用全部 LEGAL_* 规则并撤闹钟。 */
    suspend fun setHolidayEnabled(enabled: Boolean) {
        c.settings.setHolidayEnabled(enabled)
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

    /**
     * After holiday data arrives, recompute LEGAL_HOLIDAY/LEGAL_WORKDAY rules
     * that may still be parked on a 30-day probe slot. Field-level patch keeps
     * any concurrent retry state intact. No-op for other rule types.
     */
    suspend fun resyncHolidayRules() {
        val now = LocalDateTime.now()
        val holidayRules = c.repository.getRulesOnce().filter {
            // 逾期 retry 交给 catchUpMissed 补跑；此处只重算完全没有 retry 的规则。
            RuleEngine.shouldResyncHolidayRule(
                it.type, it.status == RuleStatus.ENABLED, it.retryAt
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

    /** Force-refresh holiday data from GitHub (settings toggle = explicit update). */
    suspend fun refreshHolidays() {
        val result = HolidayCalendar.refresh(appContext, force = true)
        AppLogger.i("Holiday", "manual refresh result=${result.ok} years=${result.years}")
        // Only mark the year as fetched when NEXT year's data actually arrived;
        // otherwise the Dec-17 auto pull would be suppressed forever.
        val nextYear = LocalDate.now().year + 1
        if (result.years.contains(nextYear)) c.settings.setHolidayAnnualFetchYear(LocalDate.now().year)
        // Any year arriving is useful; resync rules parked on a probe slot.
        if (result.years.isNotEmpty()) resyncHolidayRules()
        // force=true always hits the network: outcome is fetched (0) or failed (2).
        val outcome = if (result.years.isNotEmpty()) 0 else 2
        NotificationHelper.notifyHolidayRefresh(appContext, outcome, manual = true, years = result.years)
    }

    /** Auto-pull next-year holiday data on/after Dec-17 only; posts a result notification. */
    suspend fun maybeAnnualHolidayRefresh() {
        if (!c.repository.holidayEnabledOnce()) return
        val today = LocalDate.now()
        val nextYear = today.year + 1
        val nextData = HolidayCalendar.load(appContext, nextYear)
        val alreadyFetched = c.repository.holidayAnnualFetchYearOnce() >= today.year
        val inWindow = today.monthValue == 12 && today.dayOfMonth >= 17
        // Primary window: Dec-17 onward. Keep the bounded Jan catch-up fallback
        // (if we never got next-year data) — users may not open the app in late
        // December. Outside these windows, no auto pull; the settings toggle
        // still works manually and posts its own notification.
        val janFallback = today.monthValue == 1 && !alreadyFetched && nextData.days.isEmpty() &&
            !c.repository.holidayJanFallbackDoneOnce()
        if (!inWindow && !janFallback) return
        if (alreadyFetched && nextData.days.isNotEmpty()) return
        AppLogger.i(
            "Holiday",
            "annual refresh for $nextYear (inWindow=$inWindow, dataReady=${nextData.days.isNotEmpty()}, fetched=$alreadyFetched)"
        )
        val result = HolidayCalendar.refresh(appContext)
        if (janFallback) c.settings.markHolidayJanFallbackDone() // one attempt per January
        val nextFetched = result.years.contains(nextYear)
        if (nextFetched) {
            c.settings.setHolidayAnnualFetchYear(today.year)
            resyncHolidayRules()
        }
        AppLogger.i("Holiday", "annual refresh result=${result.ok} nextFetched=$nextFetched years=${result.years}")
        NotificationHelper.notifyHolidayRefresh(
            appContext, if (nextFetched) 0 else 2, manual = false, years = result.years
        )
    }

    /** Returns true when a timezone change was detected and catch-up has
     *  already been performed for the old slots. */
    suspend fun checkTimezoneAndResync(): Boolean {
        val zone = java.time.ZoneId.systemDefault()
        // Include the current UTC offset so DST shifts within the same ZoneId
        // (e.g. America/New_York) are detected too — id alone misses them.
        val offset = zone.rules.getOffset(java.time.Instant.now()).totalSeconds
        val current = "${zone.id}|$offset"
        val saved = c.repository.getSavedTimezone()
        if (saved == null) { c.settings.setSavedTimezone(current); return false }
        if (saved == current) return false
        AppLogger.i("App", "timezone $saved -> $current, catching up old slots BEFORE recomputing")

        // C2: catch up slots missed under the OLD timezone before recomputing,
        // otherwise the old slot is silently overwritten and never made up.
        c.dispatchEngine.catchUpMissed()
        c.settings.setSavedTimezone(current)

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

    suspend fun syncAlarms() {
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
