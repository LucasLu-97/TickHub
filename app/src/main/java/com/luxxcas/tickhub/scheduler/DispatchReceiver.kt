package com.luxxcas.tickhub.scheduler

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.luxxcas.tickhub.util.AppLogger

/**
 * Receives precise alarms from AlarmManager and enqueues the actual dispatch work
 * into WorkManager (so the work survives the broadcast lifecycle).
 */
class DispatchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_DISPATCH) return
        val ruleId = intent.getStringExtra(AlarmScheduler.EXTRA_RULE_ID)
        if (ruleId == null) {
            AppLogger.w("Receiver", "alarm received without ruleId")
            return
        }
        val plannedAt = intent.getLongExtra(KEY_PLANNED_AT, System.currentTimeMillis())
        // 优先用闹钟实际触发时间算 lag：漂移槽准点触发时 base plannedAt 可能已过去
        // 很久，用它算 lag 会把准点槽误判为 makeup。缺失 extra（旧闹钟）时回退 plannedAt。
        val effectiveAt = intent.getLongExtra(KEY_EFFECTIVE_AT, plannedAt)
        val now = System.currentTimeMillis()
        val lagSec = (now - effectiveAt) / 1000
        AppLogger.i("Receiver", "alarm FIRED rule=${ruleId.take(8)} lag=${lagSec}s plannedAt=$plannedAt effectiveAt=$effectiveAt -> enqueue worker")
        // A retry alarm for an overdue slot must keep isMakeup=true: on success
        // it advances from THAT slot so the serial catch-up chain continues,
        // instead of skipping all intermediate overdue slots to "now".
        // Doze/OEM 也会延迟普通闹钟：迟到超过 60 秒同样按补跑处理，否则会从
        // 当前时间推进，吞掉中间尚未触发的槽。这里以 effectiveAt 为锚点，
        // 只有实际晚于它超过 60 秒才算迟到。
        // 手动触发不经过本 Receiver（RuleViewModel 直接 enqueue 且 advance=false），
        // 因此这里的改动不影响手动豁免语义。
        val isRetry = intent.getBooleanExtra(KEY_IS_RETRY, false)
        val fromOverdue = DispatchPolicy.retryIsMakeup(isRetry, plannedAt, now) ||
            (now - effectiveAt) > 60_000L
        DispatchWorker.enqueue(context, ruleId, plannedAt, isMakeup = fromOverdue)
    }

    companion object {
        const val KEY_PLANNED_AT = "planned_at"
        const val KEY_IS_RETRY = "is_retry"
        const val KEY_EFFECTIVE_AT = "effective_at"
    }
}
