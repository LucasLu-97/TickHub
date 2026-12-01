package com.luxxcas.tickhub.scheduler

/**
 * Pure decision logic for dispatch retry / catch-up. No Android dependencies so
 * the critical state-machine decisions can be unit-tested on the JVM.
 */
object DispatchPolicy {

    const val MAX_RETRIES = 5
    const val MAX_INFRA_RETRIES = 3 // token/network infra failures must not retry forever
    const val MAX_SERIAL_CATCHUP = 5 // cap catch-up bursts after long downtime (anti-fraud / battery)
    const val RETRY_DELAY_MS = 15 * 60_000L

    /**
     * 同一 plannedAt 的重复 alarm / WorkManager 重投去重窗口。
     * 必须大于一次 dispatch 的最长耗时加 re-arm 竞态间隔；配合 plannedAt
     * 相等条件使用，不会误杀下一槽。
     */
    const val DUPLICATE_SLOT_WINDOW_MS = 10 * 60_000L

    /**
     * 是否属于“同一槽最近已成功执行过”的重复自动触发。
     * manual 永远不抑制；makeup 成功也会抑制同槽的普通 alarm，避免重复签到。
     */
    fun isRecentSlotSuccess(
        isManual: Boolean,
        succeeded: Boolean,
        sameSlot: Boolean,
        firedAt: Long?,
        now: Long
    ): Boolean = !isManual && succeeded && sameSlot &&
        (firedAt ?: 0L) > now - DUPLICATE_SLOT_WINDOW_MS

    /**
     * Whether a triggered retry alarm belongs to an overdue (makeup) slot.
     * Keeping isMakeup=true on retry lets a successful retry continue the
     * serial catch-up chain from the original slot instead of skipping all
     * still-overdue slots by advancing from "now".
     */
    fun retryIsMakeup(isRetry: Boolean, plannedAt: Long, now: Long): Boolean =
        isRetry && plannedAt < now - 60_000L

    /**
     * POST 响应丢失探测的时间窗判定（纯函数，便于 JVM 单测）。
     * run 的创建时间必须不早于本次 POST 起点前 10 秒、且不晚于当前时间后 120 秒，
     * 才算本次尝试真正创建的 run（容忍时钟偏差，又不吞掉更早的旧 run）。
     * 闭区间：两个边界值都算命中。
     */
    fun runCreatedInWindow(createdAt: Long, attemptStart: Long, now: Long): Boolean =
        createdAt >= attemptStart - 10_000L && createdAt <= now + 120_000L

    data class RunVerdict(val success: Boolean, val cancelled: Boolean)

    /**
     * Three-way verdict for a multi-workflow run's conclusions.
     * A real failure ALWAYS surfaces; all-cancelled is neutral; success mixed
     * with cancellations counts as success (the check-in did happen).
     */
    fun runVerdict(conclusions: List<String?>): RunVerdict {
        val hasFailure = conclusions.any { c -> c != null && c !in NEUTRAL_CONCLUSIONS && c != "success" }
        val hasSuccess = conclusions.any { it == "success" }
        val cancelled = conclusions.isNotEmpty() && !hasSuccess && !hasFailure &&
            conclusions.all { it in NEUTRAL_CONCLUSIONS }
        return RunVerdict(success = !hasFailure && hasSuccess, cancelled = cancelled)
    }

    private val NEUTRAL_CONCLUSIONS = setOf("cancelled", "skipped", "neutral")

    /** Whether a failed slot should retry (vs. advance to the next slot). */
    fun shouldRetry(failCount: Int): Boolean = failCount < MAX_RETRIES

    /** Infra failures (no token / no network) get their own smaller budget. */
    fun shouldRetryInfra(infraCount: Int): Boolean = infraCount < MAX_INFRA_RETRIES

    /**
     * Only genuinely permanent 4xx errors skip retries. 403 (GitHub secondary
     * rate limit), 408/425 (timeout-ish), 409 (conflict) and 429 are TRANSIENT —
     * treating them as permanent silently skips the slot (missed check-in).
     * 401 is handled separately by clearing the token.
     */
    fun isPermanentHttpError(code: Int?): Boolean = when (code) {
        400, 404, 410, 422 -> true
        else -> false
    }

    /**
     * Which workflows to dispatch on a retry of a partially-failed slot.
     * Already-successful workflows must NOT be re-sent (duplicate check-in).
     */
    fun retryWorkflowSubset(
        allWorkflowIds: List<Long>,
        failedWorkflowIds: List<Long>,
        isRetryOfSlot: Boolean
    ): List<Long> {
        if (!isRetryOfSlot || failedWorkflowIds.isEmpty()) return allWorkflowIds
        val valid = failedWorkflowIds.filter { it in allWorkflowIds }
        // Stale ids (rule edited / workflow deleted) must not fall back to ALL
        // workflows — that would re-dispatch already successful check-ins.
        // Empty leads to the existing "advance directly" path in DispatchEngine.
        return valid
    }

    /** Result of evaluating a rule during catch-up after app start / reboot. */
    enum class CatchUpAction { SKIP_NOT_DUE, SKIP_RETRY_PENDING, DISPATCH_RETRY_OVERDUE, DISPATCH_MAKEUP, SKIP_ALREADY_ATTEMPTED }

    /**
     * Decide what catch-up should do for one rule slot.
     *
     * [retryAt]/[retryPlannedAt] are the persisted retry state (survives reboot);
     * [now] current wall clock; [slotDueAt] base-or-effective due time;
     * [slotBase] base slot time (dedup key); [hasAnyLog] whether a log exists for
     * this slot.
     *
     * A persisted retry in the future means the (restored) retry alarm owns it —
     * skip. An overdue persisted retry means the alarm was lost on reboot —
     * dispatch it now so the slot cannot be stranded forever.
     */
    fun catchUpAction(
        now: Long,
        slotDueAt: Long,
        slotBase: Long,
        retryAt: Long?,
        retryPlannedAt: Long?,
        hasAnyLog: Boolean
    ): CatchUpAction {
        if (slotDueAt > now) return CatchUpAction.SKIP_NOT_DUE
        if (retryAt != null && retryPlannedAt == slotBase) {
            return if (retryAt > now) CatchUpAction.SKIP_RETRY_PENDING
            else CatchUpAction.DISPATCH_RETRY_OVERDUE
        }
        if (hasAnyLog) return CatchUpAction.SKIP_ALREADY_ATTEMPTED
        return CatchUpAction.DISPATCH_MAKEUP
    }
}
