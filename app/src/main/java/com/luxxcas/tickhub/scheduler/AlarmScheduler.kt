package com.luxxcas.tickhub.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.luxxcas.tickhub.data.Rule
import com.luxxcas.tickhub.data.RuleStatus
import com.luxxcas.tickhub.util.AppLogger
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 线程安全的日期格式化器（旧的日期格式化器非线程安全，不可做全局共享实例）。 */
private val ALARM_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/**
 * Registers precise alarms via AlarmManager.setExactAndAllowWhileIdle.
 * One alarm per enabled rule, identified by requestCode derived from rule id.
 * On Android 12+ without exact-alarm permission, falls back to a non-exact
 * alarm (still fires) and notifies the user instead of silently failing.
 */
class AlarmScheduler(private val context: Context) {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    // The heads-up is genuinely one-time per process: every onAppReady re-arms
    // all alarms, so without this the same notification is rebuilt each resume.
    @Volatile private var exactAlarmNotified = false

    /** Schedule with distinct wake time (drifted) and logical slot time (base).
     *  Logs/dedup always key on [plannedAt]; only the alarm fires at [triggerAt]. */
    fun scheduleWithSlot(rule: Rule, triggerAt: Long, plannedAt: Long) {
        if (rule.status != RuleStatus.ENABLED) return
        scheduleAt(rule.id, rule.workflowName, triggerAt, plannedAt, false)
    }

    /** Retry alarm for a failed slot: fires at [triggerAt] but keeps the original
     *  [plannedAt] so logs/dedup stay keyed to the real scheduled slot. */
    fun scheduleRetry(ruleId: String, workflowName: String, triggerAt: Long, plannedAt: Long) {
        scheduleAt(ruleId, workflowName, triggerAt, plannedAt, true)
    }

    private fun scheduleAt(ruleId: String, workflowName: String, triggerAt: Long, plannedAt: Long, isRetry: Boolean) {
        // 过期槽静默 return 会让漏签无从诊断；至少留下可搜索的警告。
        if (triggerAt <= System.currentTimeMillis()) {
            AppLogger.w(
                "Alarm",
                "skip past-due alarm rule=${ruleId.take(8)} plannedAt=$plannedAt triggerAt=$triggerAt isRetry=$isRetry now=${System.currentTimeMillis()}"
            )
            return
        }
        // effectiveAt 即实际唤醒时间：写进 PendingIntent，Receiver 据此判断
        // 是否真的迟到，避免漂移槽用 base plannedAt 算 lag 被误判为补跑。
        val pi = pendingIntentFor(ruleId, plannedAt, isRetry, triggerAt)
        val timeStr = LocalDateTime.ofInstant(Instant.ofEpochMilli(triggerAt), ZoneId.systemDefault())
            .format(ALARM_TIME_FORMATTER)
        val canExact = canScheduleExactAlarms()
        val result = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                "exact"
            } else {
                // No exact-alarm permission (Android 12+): still fire, just not exact.
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                "inexact"
            }
        }
        val mode = result.getOrDefault("failed")
        AppLogger.i("Alarm", "schedule rule=${ruleId.take(8)} wf=$workflowName at=$timeStr mode=$mode canExact=$canExact")
        if (mode == "inexact" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !exactAlarmNotified) {
            exactAlarmNotified = true
            // One-time heads-up: exact alarms are off; triggers may be delayed.
            com.luxxcas.tickhub.util.NotificationHelper.notifyExactAlarmNeeded(context)
        }
    }

    fun cancel(ruleId: String) {
        runCatching { alarmManager.cancel(pendingIntentFor(ruleId, 0L)) }
        AppLogger.i("Alarm", "cancel rule=${ruleId.take(8)}")
    }

    fun cancelAll(ruleIds: List<String>) = ruleIds.forEach { cancel(it) }

    fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else true
    }

    private fun pendingIntentFor(
        ruleId: String, plannedAt: Long, isRetry: Boolean = false, effectiveAt: Long = 0L
    ): PendingIntent {
        val intent = Intent(context, DispatchReceiver::class.java).apply {
            action = ACTION_DISPATCH
            putExtra(EXTRA_RULE_ID, ruleId)
            putExtra(DispatchReceiver.KEY_PLANNED_AT, plannedAt)
            putExtra(DispatchReceiver.KEY_IS_RETRY, isRetry)
            // 实际触发时间；cancel 用默认值 0 不影响 PendingIntent 匹配（extras 不参与身份）。
            putExtra(DispatchReceiver.KEY_EFFECTIVE_AT, effectiveAt)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getBroadcast(
            context,
            ruleId.hashCode(),
            intent,
            flags
        )
    }

    companion object {
        const val ACTION_DISPATCH = "com.luxxcas.tickhub.action.DISPATCH"
        const val EXTRA_RULE_ID = "rule_id"
    }
}
