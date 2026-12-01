package com.luxxcas.tickhub.scheduler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the critical dispatch state-machine decisions that caused a
 * missed check-in (C1) and duplicate dispatch (M1) in earlier versions.
 */
class DispatchPolicyTest {

    private val now = 1_700_000_000_000L
    private val base = now - 60_000L // slot due 1 minute ago

    @Test
    fun `infra failures get a smaller retry budget than dispatch failures`() {
        assertTrue(DispatchPolicy.shouldRetryInfra(0))
        assertTrue(DispatchPolicy.shouldRetryInfra(2))
        assertFalse(DispatchPolicy.shouldRetryInfra(3)) // cap: no endless 15-min wakes
        // Dispatch failures still get the full budget.
        assertTrue(DispatchPolicy.shouldRetry(4))
    }

    @Test
    fun `permanent HTTP errors skip retries while rate-limits and 5xx retry`() {
        assertTrue(DispatchPolicy.isPermanentHttpError(400))
        assertTrue(DispatchPolicy.isPermanentHttpError(404))
        assertTrue(DispatchPolicy.isPermanentHttpError(410))
        assertTrue(DispatchPolicy.isPermanentHttpError(422))
        // GitHub secondary rate limit (403) / timeout / conflict / rate limit
        // are TRANSIENT — skipping them means a missed check-in.
        assertFalse(DispatchPolicy.isPermanentHttpError(403))
        assertFalse(DispatchPolicy.isPermanentHttpError(408))
        assertFalse(DispatchPolicy.isPermanentHttpError(409))
        assertFalse(DispatchPolicy.isPermanentHttpError(425))
        assertFalse(DispatchPolicy.isPermanentHttpError(429))
        assertFalse(DispatchPolicy.isPermanentHttpError(401)) // handled separately
        assertFalse(DispatchPolicy.isPermanentHttpError(500))
        assertFalse(DispatchPolicy.isPermanentHttpError(null)) // network error
    }

    @Test
    fun `shouldRetry up to MAX_RETRIES-1 then advance`() {
        assertTrue(DispatchPolicy.shouldRetry(0))
        assertTrue(DispatchPolicy.shouldRetry(4))
        assertFalse(DispatchPolicy.shouldRetry(5)) // exhausted -> advance
        assertFalse(DispatchPolicy.shouldRetry(9))
    }

    @Test
    fun `retry dispatches ONLY failed workflows, never already-successful ones`() {
        val all = listOf(1L, 2L, 3L)
        // Two failed, one succeeded -> retry only the two.
        assertEquals(listOf(1L, 3L), DispatchPolicy.retryWorkflowSubset(all, listOf(1L, 3L), isRetryOfSlot = true))
        // Normal (non-retry) slot -> all workflows.
        assertEquals(all, DispatchPolicy.retryWorkflowSubset(all, listOf(1L, 3L), isRetryOfSlot = false))
        // Retry with stale/invalid failed ids -> empty (advance), never re-send
        // workflows that were already successful.
        assertEquals(emptyList<Long>(), DispatchPolicy.retryWorkflowSubset(all, listOf(99L), isRetryOfSlot = true))
    }

    @Test
    fun `C1 - failed slot is NOT stranded after reboot when retry time passed`() {
        // Root cause of the missed check-in: retry alarm is in-memory only, lost on
        // reboot. With a persisted retryAt in the past, catchUp must dispatch now.
        val action = DispatchPolicy.catchUpAction(
            now = now, slotDueAt = base, slotBase = base,
            retryAt = now - 1_000L, retryPlannedAt = base, hasAnyLog = true
        )
        assertEquals(DispatchPolicy.CatchUpAction.DISPATCH_RETRY_OVERDUE, action)
    }

    @Test
    fun `future persisted retry is left to the restored alarm (no double dispatch)`() {
        val action = DispatchPolicy.catchUpAction(
            now = now, slotDueAt = base, slotBase = base,
            retryAt = now + 60_000L, retryPlannedAt = base, hasAnyLog = true
        )
        assertEquals(DispatchPolicy.CatchUpAction.SKIP_RETRY_PENDING, action)
    }

    @Test
    fun `already attempted slot is skipped, unattempted slot is made up`() {
        val attempted = DispatchPolicy.catchUpAction(now, base, base, null, null, hasAnyLog = true)
        val unattempted = DispatchPolicy.catchUpAction(now, base, base, null, null, hasAnyLog = false)
        assertEquals(DispatchPolicy.CatchUpAction.SKIP_ALREADY_ATTEMPTED, attempted)
        assertEquals(DispatchPolicy.CatchUpAction.DISPATCH_MAKEUP, unattempted)
    }

    @Test
    fun `slot not yet due is skipped (no early duplicate in drift window)`() {
        val future = now + 60_000L
        val action = DispatchPolicy.catchUpAction(now, future, base, null, null, hasAnyLog = false)
        assertEquals(DispatchPolicy.CatchUpAction.SKIP_NOT_DUE, action)
    }

    @Test
    fun `retry state for a different slot does not affect current slot`() {
        // retryPlannedAt must match this base; a stale retry for another slot is ignored.
        val action = DispatchPolicy.catchUpAction(
            now = now, slotDueAt = base, slotBase = base,
            retryAt = now + 60_000L, retryPlannedAt = base - 86_400_000L, hasAnyLog = false
        )
        assertEquals(DispatchPolicy.CatchUpAction.DISPATCH_MAKEUP, action)
    }

    @Test
    fun `run verdict - all success`() {
        val v = DispatchPolicy.runVerdict(listOf("success", "success"))
        assertTrue(v.success); assertFalse(v.cancelled)
    }

    @Test
    fun `run verdict - success plus cancelled counts as success not failure`() {
        val v = DispatchPolicy.runVerdict(listOf("success", "cancelled"))
        assertTrue(v.success); assertFalse(v.cancelled)
    }

    @Test
    fun `run verdict - failure always surfaces even with a success`() {
        val v = DispatchPolicy.runVerdict(listOf("success", "failure"))
        assertFalse(v.success); assertFalse(v.cancelled)
    }

    @Test
    fun `run verdict - all cancelled is neutral`() {
        val v = DispatchPolicy.runVerdict(listOf("cancelled", "skipped", "neutral"))
        assertFalse(v.success); assertTrue(v.cancelled)
    }

    @Test
    fun `run verdict - empty is neither success nor cancelled`() {
        val v = DispatchPolicy.runVerdict(emptyList())
        assertFalse(v.success); assertFalse(v.cancelled)
    }

    @Test
    fun `run created window - only runs near this POST count as success`() {
        val attemptStart = now
        // attemptStart-10s 之前：明显早于本次 POST 的旧 run，不算。
        assertFalse(DispatchPolicy.runCreatedInWindow(attemptStart - 10_001L, attemptStart, now))
        // 闭区间下界：正好 attemptStart-10s 算命中。
        assertTrue(DispatchPolicy.runCreatedInWindow(attemptStart - 10_000L, attemptStart, now))
        // 本次 POST 附近与窗口内都算。
        assertTrue(DispatchPolicy.runCreatedInWindow(attemptStart + 1_000L, attemptStart, now))
        // 闭区间上界：正好 now+120s 算命中。
        assertTrue(DispatchPolicy.runCreatedInWindow(now + 120_000L, attemptStart, now))
        // now+120s 之后：时钟偏差过大，不算。
        assertFalse(DispatchPolicy.runCreatedInWindow(now + 120_001L, attemptStart, now))
    }

    @Test
    fun `retry of overdue slot stays makeup to continue catch-up chain`() {
        val now = 1_700_000_000_000L
        // Retry for a slot 3 days overdue: must stay makeup so success advances
        // from that slot (chain continues) instead of skipping to now.
        assertTrue(DispatchPolicy.retryIsMakeup(true, now - 3 * 86_400_000L, now))
        // Retry for a recent slot: not a makeup (normal retry).
        assertFalse(DispatchPolicy.retryIsMakeup(true, now - 1_000L, now))
        // Non-retry alarm: never makeup, regardless of slot age.
        assertFalse(DispatchPolicy.retryIsMakeup(false, now - 3 * 86_400_000L, now))
    }

    @Test
    fun `same slot recent success suppresses duplicate alarm including 26s gap`() {
        val firedAt = now - 26_000L // 实测重复间隔：旧 20s 窗口会漏掉
        assertTrue(
            DispatchPolicy.isRecentSlotSuccess(
                isManual = false, succeeded = true, sameSlot = true,
                firedAt = firedAt, now = now
            )
        )
        // 边界外（10 分钟后）才放行。
        assertFalse(
            DispatchPolicy.isRecentSlotSuccess(
                isManual = false, succeeded = true, sameSlot = true,
                firedAt = now - DispatchPolicy.DUPLICATE_SLOT_WINDOW_MS - 1,
                now = now
            )
        )
        // 下一槽（sameSlot=false）不能抑制。
        assertFalse(
            DispatchPolicy.isRecentSlotSuccess(
                isManual = false, succeeded = true, sameSlot = false,
                firedAt = firedAt, now = now
            )
        )
        // 手动触发永远不抑制后续自动槽。
        assertFalse(
            DispatchPolicy.isRecentSlotSuccess(
                isManual = true, succeeded = true, sameSlot = true,
                firedAt = firedAt, now = now
            )
        )
        // 失败日志不构成去重依据。
        assertFalse(
            DispatchPolicy.isRecentSlotSuccess(
                isManual = false, succeeded = false, sameSlot = true,
                firedAt = firedAt, now = now
            )
        )
    }
}
