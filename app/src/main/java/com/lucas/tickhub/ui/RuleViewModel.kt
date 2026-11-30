package com.lucas.tickhub.ui
import com.lucas.tickhub.di.AppGraph

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lucas.tickhub.data.Rule
import com.lucas.tickhub.data.RuleStatus
import com.lucas.tickhub.domain.RuleEngine
import com.lucas.tickhub.scheduler.DispatchWorker
import com.lucas.tickhub.util.AppLogger
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Rule CRUD, alarm registration, catch-up and rule-based manual trigger. */
class RuleViewModel(app: Application) : AndroidViewModel(app) {

    private val c = AppGraph.get(app)

    // 按 ruleId 去重：手动触发的 unique work 名含 plannedAt，双击会生成两个不同
    // 名字的 WorkRequest，WorkManager 的 KEEP 策略挡不住，用 CAS + 冷却窗口兜住。
    private val triggerBusy = ConcurrentHashMap<String, AtomicBoolean>()

    val rules get() = c.rules
    val snapshot get() = c.snapshot
    val runningExecutions get() = c.runningExecutions
    val showExecutionStatusFlow: StateFlow<Boolean> get() = c.showExecutionStatusFlow
    val orders get() = c.orders

    fun saveRule(rule: Rule) {
        viewModelScope.launch {
            val (next, effective) = c.repository.computeNextFire(rule, LocalDateTime.now())
            val base = next?.let { RuleEngine.toEpochMillis(it) }
            val finalRule = rule.copy(
                nextFireAt = base,
                effectiveFireAt = effective,
                createdAt = if (rule.createdAt == 0L) System.currentTimeMillis() else rule.createdAt
            )
            c.repository.saveRule(finalRule)
            c.alarmScheduler.cancel(rule.id)
            if (finalRule.status == RuleStatus.ENABLED && effective != null && base != null) {
                c.alarmScheduler.scheduleWithSlot(finalRule, triggerAt = effective, plannedAt = base)
            }
        }
    }

    fun deleteRule(id: String) {
        viewModelScope.launch {
            c.alarmScheduler.cancel(id)
            c.repository.deleteRule(id)
        }
    }

    fun setRuleEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            c.repository.setRuleEnabled(id, enabled)
            var rule = c.repository.getRuleOnce(id) ?: return@launch
            if (!enabled) {
                c.alarmScheduler.cancel(id)
                return@launch
            }
            // If the stored slot is in the past (rule was disabled across its
            // fire time), recompute from now instead of registering a dead alarm.
            val stored = rule.effectiveFireAt ?: rule.nextFireAt ?: 0L
            if (stored <= System.currentTimeMillis()) {
                val (next, effective) = c.repository.computeNextFire(rule, LocalDateTime.now())
                if (next == null || effective == null) {
                    AppLogger.w("App", "rule=$id re-enable: no future slot, mark COMPLETED")
                    c.repository.updateRuleFields(id) { cur ->
                        cur.copy(status = RuleStatus.COMPLETED, nextFireAt = null, effectiveFireAt = null)
                    }
                    return@launch
                }
                // Field-level patch (M3): don't overwrite a concurrent retry state.
                rule = c.repository.updateRuleFields(id) { cur ->
                    cur.copy(nextFireAt = RuleEngine.toEpochMillis(next), effectiveFireAt = effective)
                } ?: return@launch
            }
            val base = rule.nextFireAt ?: return@launch
            c.alarmScheduler.scheduleWithSlot(rule, triggerAt = rule.effectiveFireAt ?: base, plannedAt = base)
        }
    }

    /** Manually trigger a rule now: log + track, but do NOT advance/reschedule the
     *  user's planned slot (a manual test or extra check-in must not consume it). */
    fun triggerNow(rule: Rule) {
        val busy = triggerBusy.computeIfAbsent(rule.id) { AtomicBoolean(false) }
        if (!busy.compareAndSet(false, true)) return // 同一 rule 的重复点击直接丢弃
        DispatchWorker.enqueue(getApplication(), rule.id, System.currentTimeMillis(), isMakeup = false, advance = false)
        viewModelScope.launch {
            delay(800L) // 冷却窗口：窗口结束前同一 rule 不再接受触发
            busy.set(false)
        }
    }

    fun saveOrder(kind: String, ids: List<String>) {
        c.settings.saveOrder(kind, ids)
    }

    suspend fun readOrder(kind: String): List<String> = c.orders.value[kind] ?: c.repository.readOrder(kind)

    fun <T> applyOrder(list: List<T>, order: List<String>, idOf: (T) -> String): List<T> =
        c.repository.applyOrder(list, order, idOf)
}
