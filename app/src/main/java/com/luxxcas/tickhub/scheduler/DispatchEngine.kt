package com.luxxcas.tickhub.scheduler

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PowerManager
import com.luxxcas.tickhub.data.Rule
import com.luxxcas.tickhub.data.RuleStatus
import com.luxxcas.tickhub.data.TriggerLog
import com.luxxcas.tickhub.data.TriggerStatus
import com.luxxcas.tickhub.data.TokenStore
import com.luxxcas.tickhub.domain.RuleEngine
import com.luxxcas.tickhub.network.ApiResult
import com.luxxcas.tickhub.network.GitHubApi
import com.luxxcas.tickhub.repository.AppRepository
import com.luxxcas.tickhub.util.AppLogger
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * Core dispatch execution shared by the alarm Worker and the catch-up path.
 * Flow: wait for network (with timeout) -> POST /dispatches (retry x3) ->
 * log result -> compute next fire -> reschedule.
 */
class DispatchEngine(
    private val context: Context,
    /** 401 callback registered by the composition root (no-op in isolation). */
    private val onAuthExpired: () -> Unit = {},
    /** Dependencies come from the composition root so UI and background share
     *  the same instances. Defaults are kept for isolated/test construction. */
    private val api: GitHubApi = GitHubApi(),
    private val tokenStore: TokenStore = TokenStore(context),
    private val repository: AppRepository = AppRepository(context, api),
    private val alarmScheduler: AlarmScheduler = AlarmScheduler(context)
) {

    companion object {
        const val RETRY_DELAY_MS = DispatchPolicy.RETRY_DELAY_MS

        /** 进程内正在补跑的规则标记。catchUpMissed 与串行链共用：多次 ON_RESUME
         *  不能为同一规则并行启动多条链，否则各自从 depth=0 开始会绕过
         *  MAX_SERIAL_CATCHUP。链结束或达上限时移除。 */
        private val catchUpInProgress = ConcurrentHashMap.newKeySet<String>()

        /** 进程内同槽在途标记：alarm 与 re-arm 交错产生两条 WorkManager 任务时，
         *  第二条在业务层直接跳过，避免 TOCTOU（都还没写成功日志）重复 dispatch。 */
        private val dispatchingSlots = ConcurrentHashMap.newKeySet<String>()
    }

    suspend fun markRunning(ruleId: String, startAt: Long) = repository.markRunning(ruleId, startAt)
    suspend fun markDone(ruleId: String) = repository.markDone(ruleId)

    /**
     * Catch up rule slots whose effective time has passed but were not attempted.
     * Shared by app start (SettingsViewModel via AppGraph) and device boot (BootReceiver) so missed
     * slots during shutdown are recovered without requiring the user to open the app.
     * Due check uses effectiveFireAt (drifted); dedup key stays the base slot.
     */
    suspend fun catchUpMissed(): Int {
        val now = System.currentTimeMillis()
        // 一次快照读取：rules/logs/snapshot/runTracking/runningStart 全部同源，
        // 避免多次 DataStore 读取之间出现规则状态漂移。
        val snap = repository.readDispatchSnapshot()
        val rules = snap.rules.filter { it.status == RuleStatus.ENABLED }
        val logs = snap.logs
        var count = 0
        for (rule in rules) {
            val base = rule.nextFireAt ?: continue
            val dueAt = rule.effectiveFireAt ?: base
            val hasAnyLog = logs.any { it.ruleId == rule.id && it.plannedAt == base }
            when (DispatchPolicy.catchUpAction(now, dueAt, base, rule.retryAt, rule.retryPlannedAt, hasAnyLog)) {
                DispatchPolicy.CatchUpAction.SKIP_NOT_DUE,
                DispatchPolicy.CatchUpAction.SKIP_RETRY_PENDING,
                DispatchPolicy.CatchUpAction.SKIP_ALREADY_ATTEMPTED -> continue
                DispatchPolicy.CatchUpAction.DISPATCH_RETRY_OVERDUE ->
                    AppLogger.w("Engine", "catchUp RETRY overdue rule=${rule.id.take(8)} slot=$base retryAt=${rule.retryAt}")
                DispatchPolicy.CatchUpAction.DISPATCH_MAKEUP ->
                    AppLogger.w("Engine", "catchUp MAKEUP rule=${rule.id.take(8)} due=$dueAt base=$base")
            }
            // 进程内互斥：同一规则只允许一条补跑链。add 是原子的，避免两次
            // ON_RESUME 并发进来都为该规则入队一条从 depth=0 开始的链，
            // 从而绕过 MAX_SERIAL_CATCHUP 的刷屏/耗电上限。
            if (!catchUpInProgress.add(rule.id)) {
                AppLogger.w("Engine", "catchUp already in progress rule=${rule.id.take(8)} -> skip")
                continue
            }
            DispatchWorker.enqueue(context, rule.id, base, isMakeup = true)
            count++
        }
        return count
    }

    /** Execute a rule dispatch. Returns the resulting status. */
    suspend fun execute(ruleId: String, isMakeup: Boolean, plannedAt: Long, advance: Boolean = true, chainDepth: Int = 0): TriggerStatus {
        // 同槽在途去重：手动触发（advance=false）永远放行；自动槽在同一进程
        // 内只允许一条链执行，挡住 alarm 重投/re-arm 交错造成的并发双 dispatch。
        val slotKey = "$ruleId:$plannedAt"
        if (advance && !dispatchingSlots.add(slotKey)) {
            AppLogger.w("Engine", "slot already dispatching rule=${ruleId.take(8)} slot=$plannedAt -> skip")
            return TriggerStatus.SKIPPED
        }
        // 补跑链（catchUpMissed / 迟到普通槽 / retry 闹钟）占用进程内标记，
        // catchUpMissed 看到标记就不会再为同一规则另起一条链。
        if (isMakeup && chainDepth == 0) catchUpInProgress.add(ruleId)
        var chainContinues = false
        return try {
            executeImpl(ruleId, isMakeup, plannedAt, advance, chainDepth) { chainContinues = true }
        } finally {
            // 链要么已入队下一槽（保留标记），要么在此结束：成功、失败、
            // 提前返回、达上限都要释放，否则会永久挡住后续 catchUp。
            if (isMakeup && !chainContinues) catchUpInProgress.remove(ruleId)
            dispatchingSlots.remove(slotKey)
        }
    }

    /** 真正的执行体；[onChainContinues] 只在成功入队下一补跑槽时回调。 */
    private suspend fun executeImpl(
        ruleId: String, isMakeup: Boolean, plannedAt: Long,
        advance: Boolean, chainDepth: Int, onChainContinues: () -> Unit
    ): TriggerStatus {
        // 单次快照替代原先的 getRuleOnce/getLogsOnce/getSnapshotOnce/
        // isRunTrackingEnabledOnce/runningStartOnce —— 全部取自同一份一致性视图。
        val snap = repository.readDispatchSnapshot()
        val rule = snap.rules.firstOrNull { it.id == ruleId }
        if (rule == null) {
            AppLogger.e("Engine", "rule not found: ${ruleId.take(8)}")
            return TriggerStatus.FAILED
        }
        // C-1: an in-flight Worker may resume AFTER the user disabled the rule.
        // Automatic dispatch (advance=true) must not fire for a non-ENABLED rule;
        // manual trigger (advance=false) is always allowed.
        if (advance && rule.status != RuleStatus.ENABLED) {
            AppLogger.w("Engine", "rule=${ruleId.take(8)} status=${rule.status} -> skip dispatch")
            return TriggerStatus.SKIPPED
        }
        // 同一 plannedAt 的重复 alarm / WorkManager 重投去重。
        // CRITICAL: only count AUTOMATIC logs. A manual "trigger now" success
        // must NOT suppress the following scheduled slot — doing so stranded
        // the slot until catchUp (and lost the check-in if the app stayed shut).
        // 窗口放大到 10 分钟但限定 plannedAt 相等，能挡住实测 26 秒间隔的重复
        // 投递，又不会吞掉 05:00 / 18:30 这样的下一槽。
        val now = System.currentTimeMillis()
        val recentAutoSuccess = snap.logs.any {
            DispatchPolicy.isRecentSlotSuccess(
                isManual = it.isManual,
                succeeded = it.status == TriggerStatus.SUCCESS || it.status == TriggerStatus.MAKEUP,
                sameSlot = it.ruleId == ruleId && it.plannedAt == plannedAt,
                firedAt = it.firedAt,
                now = now
            )
        }
        // Dedupe ONLY automatic scheduled runs. A manual "trigger now" must
        // always execute even if an automatic run happened seconds ago.
        if (recentAutoSuccess && advance) {
            AppLogger.w("Engine", "rule=${ruleId.take(8)} same slot dispatched recently -> skip duplicate")
            return TriggerStatus.SKIPPED
        }
        // P0 guard: a holiday rule's "probe" slot was scheduled while calendar
        // data was missing. When that alarm fires, it must NOT perform a real
        // check-in on an ordinary day. Re-validate the slot against the calendar
        // before dispatching; if data is still missing or the date is not a real
        // holiday/workday, skip and recompute so the rule stays alive. Manual
        // triggers (advance=false) are exempt — an explicit tap always dispatches.
        // 自动槽（含 makeup/retry）按 base plannedAt 校验假日归属：漂移只改变
        // 唤醒时刻，深夜槽跨零点不能让已排定的假日槽被误判成次日而跳过。
        if (advance && !repository.isHolidaySlotValid(
                rule, RuleEngine.holidayValidationAt(plannedAt, rule.effectiveFireAt)
            )) {
            AppLogger.w("Engine", "rule=${rule.id.take(8)} slot not a valid holiday/workday (data missing or mismatch) -> skip, recompute")
            val (next, effective) = repository.computeNextFire(rule, java.time.LocalDateTime.now())
            val base = next?.let { RuleEngine.toEpochMillis(it) }
            repository.updateRuleFields(rule.id) { cur ->
                cur.copy(
                    // Preserve the LATEST status: a concurrent disable must not be
                    // resurrected by this recompute.
                    nextFireAt = base, effectiveFireAt = effective, status = cur.status,
                    // Clear stale retry state from the old slot — recomputing from
                    // `now` supersedes it; keeping it would leave dirty fields and
                    // could mislead a later sync into re-arming an obsolete retry.
                    retryAt = null, retryPlannedAt = null, retryFailedWfIds = emptyList()
                )
            }?.let { updated ->
                alarmScheduler.cancel(updated.id)
                if (base != null && effective != null) alarmScheduler.scheduleWithSlot(updated, effective, base)
            }
            return TriggerStatus.SKIPPED
        }
        // On a retry of a partially-failed slot, dispatch ONLY the workflows that
        // failed — re-sending already-successful ones causes duplicate check-ins.
        val isRetry = rule.retryPlannedAt == plannedAt && rule.retryFailedWfIds.isNotEmpty()
        val workflowIds = DispatchPolicy.retryWorkflowSubset(
            rule.resolvedWorkflowIds(), rule.retryFailedWfIds, isRetry
        )
        // 调试日志不写仓库全名/用户名（私有仓库名属于敏感信息）。
        AppLogger.i("Engine", "execute rule=${ruleId.take(8)} wfs=${workflowIds.size} retry=$isRetry makeup=$isMakeup")
        if (workflowIds.isEmpty()) {
            // No workflow selected: retrying 5 times over 75min is pure noise.
            AppLogger.w("Engine", "rule=${ruleId.take(8)} has no workflows -> advance directly")
            // Respect the caller's advance flag: a manual trigger on a rule with
            // no workflows must not consume the planned slot either.
            val transition = buildTransition(rule, plannedAt, allSuccess = true, advance = advance, emptyList(), null, if (isMakeup) plannedAt else null, snap.logs)
            val log = com.luxxcas.tickhub.data.TriggerLog(
                id = java.util.UUID.randomUUID().toString(), ruleId = rule.id,
                workflowName = rule.workflowName, workflowNames = rule.workflowNames,
                repoFullName = rule.repoFullName, plannedAt = plannedAt,
                firedAt = System.currentTimeMillis(), status = TriggerStatus.SKIPPED,
                errorMessage = "规则未选择任何工作流", errorKey = "规则未选择任何工作流",
                isManual = !advance
            )
            repository.commitDispatchOutcome(log, false, ruleId, transition)?.let { postCommitSchedule(it, transition) }
            return TriggerStatus.SKIPPED
        }
        val token = tokenStore.getToken()
        if (token == null) {
            AppLogger.e("Engine", "token missing -> retry (user may re-login)")
            commitInfraFailure(rule, plannedAt, isMakeup, TriggerStatus.SKIPPED,
                "未登录，token 缺失", "未登录，token 缺失", emptyList(), permanent = false, advance = advance, logs = snap.logs)
            return TriggerStatus.FAILED
        }

        // 固定上限，直接取常量，不再额外读一次 repository。
        val waitMinutes = AppRepository.NETWORK_WAIT_MINUTES
        AppLogger.d("Engine", "network check start (timeout=${waitMinutes}min)")
        val networkOk = waitForNetwork(waitMinutes)
        AppLogger.i("Engine", "network ready=$networkOk")
        if (!networkOk) {
            commitInfraFailure(rule, plannedAt, isMakeup, TriggerStatus.SKIPPED,
                "等待网络超时（${waitMinutes}分钟）", "等待网络超时（{0}分钟）", listOf("$waitMinutes"), permanent = false, advance = advance, logs = snap.logs)
            return TriggerStatus.FAILED
        }

        // small delay for network stack / DNS to stabilize
        delay(1_500)

        // parse owner/repo from "owner/repo"
        val parts = rule.repoFullName.split("/")
        if (parts.size != 2) {
            AppLogger.e("Engine", "invalid repo name configured -> permanent failure")
            commitInfraFailure(rule, plannedAt, isMakeup, TriggerStatus.FAILED,
                "仓库名无效：${rule.repoFullName}", "仓库名无效：{0}", listOf(rule.repoFullName), permanent = true, advance = advance, logs = snap.logs)
            return TriggerStatus.FAILED
        }

        // Use the repo's actual default branch (not a hard-coded "main").
        val ref = snap.snapshot.repos.firstOrNull { it.fullName == rule.repoFullName }?.defaultBranch?.takeIf { it.isNotBlank() } ?: "main"

        // dispatch every selected workflow (concurrently via coroutines), all must succeed
        // 响应丢失探测的时间锚点：必须在 POST 之前记录，且所有重试共用同一锚点，
        // 这样上一次尝试真正创建的 run 仍可被识别，而更早的旧 run 不会被误判。
        val attemptStart = System.currentTimeMillis()
        data class WfResult(val wfId: Long, val success: Boolean, val httpCode: Int?, val error: String?)
        val results = kotlinx.coroutines.coroutineScope {
            workflowIds.map { wfId ->
                async(kotlinx.coroutines.Dispatchers.IO) {
                    var lastError: String? = null
                    var lastCode: Int? = null
                    var success = false
                    val delays = longArrayOf(1_000, 4_000, 16_000)
                    for (attempt in 0..2) {
                        when (val result = api.dispatchWorkflow(token, parts[0], parts[1], wfId, ref)) {
                            is ApiResult.Success -> {
                                lastCode = result.data
                                success = true
                                AppLogger.i("Engine", "dispatch wfId=$wfId SUCCESS http=${result.data} attempt=${attempt + 1}")
                                break
                            }
                            is ApiResult.Error -> {
                                lastError = result.message
                                lastCode = result.code
                                AppLogger.w("Engine", "dispatch wfId=$wfId attempt ${attempt + 1} FAILED http=${result.code} errKey=${result.errorKey ?: "unknown"}")
                                // Don't waste 1+4+16s retrying non-transient 4xx
                                // (401 token revoked, 422 bad params, 404 missing).
                                val code = result.code
                                if (DispatchPolicy.isPermanentHttpError(code) || code == 401) break
                                if (attempt < 2) {
                                    // A POST can reach GitHub and create a run, but the
                                    // 204 response gets lost in transit (IOException /
                                    // gateway 5xx). Retrying blindly would create a
                                    // SECOND run = duplicate check-in. Check whether a
                                    // run was just created before retrying.
                                    val justCreated = runCatching {
                                        api.listWorkflowRuns(token, parts[0], parts[1], wfId, 5)
                                    }.getOrNull()
                                    val recentRuns = when (justCreated) {
                                        is ApiResult.Success -> justCreated.data.workflowRuns
                                        else -> emptyList()
                                    }
                                    val alreadyFired = recentRuns.any { run ->
                                        val t = runCatching {
                                            java.time.Instant.parse(run.createdAt).toEpochMilli()
                                        }.getOrNull() ?: 0L
                                        // 时间窗判定抽成 DispatchPolicy 纯函数：
                                        // 以 attemptStart（POST 起点）为锚点，只有本次
                                        // POST 附近创建的 run 才算成功，旧 run 一律不算。
                                        DispatchPolicy.runCreatedInWindow(t, attemptStart, System.currentTimeMillis())
                                    }
                                    if (alreadyFired) {
                                        AppLogger.w("Engine", "dispatch wfId=$wfId response lost but run exists -> treat as SUCCESS, no retry")
                                        success = true
                                        lastCode = 204
                                        break
                                    }
                                    // 探测失败（查询失败或没有本次 POST 的新 run）时不动
                                    // lastError：保留 POST 的原始错误继续按原错误重试。
                                    delay(delays[attempt])
                                }
                            }
                        }
                    }
                    WfResult(wfId, success, if (success) lastCode ?: 204 else lastCode, if (success) null else lastError)
                }
            }.map { it.await() }
        }

        val failedWfIds = results.filter { !it.success }.map { it.wfId }
        val allSuccess = results.isNotEmpty() && failedWfIds.isEmpty()
        val lastError = results.firstOrNull { !it.success }?.error
        // Keep the FAILED result's actual HTTP code (401/422/500) for diagnosis.
        val httpCode = if (allSuccess) 204 else results.firstOrNull { !it.success }?.httpCode
        val status = if (allSuccess) {
            if (isMakeup) TriggerStatus.MAKEUP else TriggerStatus.SUCCESS
        } else TriggerStatus.FAILED

        // The "execution result notification" switch also gates tracking itself:
        // turning it off avoids the whole ~5h polling chain and its DataStore
        // writes — a real power saving, not just silence.
        val startTracking = allSuccess && parts.size == 2 && snap.runTracking
        val logId = java.util.UUID.randomUUID().toString()
        val log = com.luxxcas.tickhub.data.TriggerLog(
            id = logId,
            ruleId = rule.id,
            workflowName = rule.workflowName,
            workflowNames = rule.workflowNames.ifEmpty { listOfNotNull(rule.workflowName.takeIf { it.isNotBlank() }) },
            repoFullName = rule.repoFullName,
            plannedAt = plannedAt,
            firedAt = System.currentTimeMillis(),
            status = status,
            httpCode = httpCode,
            errorMessage = if (allSuccess) null else "工作流 $failedWfIds 触发失败：$lastError",
            errorKey = if (allSuccess) null else "工作流 {0} 触发失败：{1}",
            errorArgs = if (allSuccess) emptyList() else listOf(failedWfIds.joinToString(), lastError.orEmpty()),
            isMakeup = isMakeup,
            isManual = !advance,
            // On a partial-failure retry only the FAILED subset was re-dispatched.
            // Restrict tracking to that subset: otherwise RunTracker waits for the
            // already-successful workflows too, whose original runs fall outside
            // the 2-minute discovery window -> 5h poll + false "unconfirmed" notice.
            trackWorkflowIds = if (isRetry) workflowIds else emptyList(),
            // Keep names aligned with the tracked subset so the completion
            // notification never claims more workflows than it really tracked.
            trackWorkflowNames = if (isRetry) {
                val idToName = rule.resolvedWorkflowIds().zip(rule.workflowNames).toMap()
                workflowIds.mapNotNull { idToName[it] }
            } else emptyList(),
            durationMs = System.currentTimeMillis() - (snap.runningStart ?: System.currentTimeMillis())
        )

        // CRITICAL: compute the rule transition BEFORE the atomic commit, then write
        // log + rule state in ONE transaction. No "log written but slot stranded" window.
        val transition = buildTransition(rule, plannedAt, allSuccess, advance, failedWfIds, httpCode, if (isMakeup) plannedAt else null, snap.logs)
        val updated = repository.commitDispatchOutcome(log, startTracking, rule.id, transition)

        // Re-register alarm from the COMMITTED rule FIRST: anything below can throw
        // (e.g. tracker enqueue), and a late failure must never leave the slot
        // committed but with no alarm armed.
        updated?.let { postCommitSchedule(it, transition) }

        if (startTracking) {
            // 跟踪链只是结果通知，不能反过来影响已提交的槽位闹钟。
            runCatching { RunTrackerWorker.enqueue(context, logId, rule.id) }
                .onSuccess { AppLogger.i("Engine", "tracking started log=${logId.take(8)}") }
                .onFailure { AppLogger.e("Engine", "tracking enqueue failed log=${logId.take(8)}", it) }
        }

        // Serial catch-up: if this was a makeup slot and the committed next slot
        // is STILL overdue, chain one more makeup. Each make-up advances from its
        // own slot (see makeupSlot above), so overdue slots are covered in order
        // rather than skipped to "now". Hard cap avoids a burst after long downtime.
        if (isMakeup && allSuccess && advance && updated?.status == RuleStatus.ENABLED) {
            val nextBase = updated.nextFireAt
            if (nextBase != null && nextBase < System.currentTimeMillis() - 60_000L) {
                // Depth is passed per-batch (not counted from history): a rule with
                // old MAKEUP logs must still be able to catch up fully next time.
                if (chainDepth < DispatchPolicy.MAX_SERIAL_CATCHUP - 1) {
                    AppLogger.w("Engine", "catchUp chain rule=${rule.id.take(8)} nextOverdue=$nextBase (depth=$chainDepth)")
                    DispatchWorker.enqueue(context, rule.id, nextBase, isMakeup = true, chainDepth = chainDepth + 1)
                    // 标记保留到下一槽结束；达上限/下一槽不再 overdue 时由
                    // execute 的 finally 释放，避免多次 ON_RESUME 叠加新链。
                    onChainContinues()
                } else {
                    AppLogger.w("Engine", "catchUp chain capped rule=${rule.id.take(8)} at depth=$chainDepth")
                }
            }
        }
        return status
    }

    /**
     * Infrastructure failure (no token / no network / bad config): the dispatch
     * was never attempted, so it must NOT consume the retry budget (MAX_RETRIES).
     * Write a SKIPPED log (not FAILED) and keep the slot alive via a persisted
     * retry — atomically. A config error (bad repo name) cannot self-heal, so it
     * advances directly instead of retrying pointlessly.
     */
    private suspend fun commitInfraFailure(
        rule: Rule, plannedAt: Long, isMakeup: Boolean,
        status: TriggerStatus, errorMessage: String, errorKey: String, errorArgs: List<String>,
        permanent: Boolean, advance: Boolean, logs: List<TriggerLog>
    ) {
        val log = com.luxxcas.tickhub.data.TriggerLog(
            id = java.util.UUID.randomUUID().toString(), ruleId = rule.id,
            workflowName = rule.workflowName, workflowNames = rule.workflowNames,
            repoFullName = rule.repoFullName, plannedAt = plannedAt,
            firedAt = System.currentTimeMillis(), status = status,
            errorMessage = errorMessage, errorKey = errorKey, errorArgs = errorArgs,
            isMakeup = isMakeup, isManual = !advance
        )
        val transition = if (!advance) {
            // Manual trigger: don't arm a retry, and don't overwrite whatever a
            // concurrent automatic Worker has already written.
            com.luxxcas.tickhub.repository.DispatchTransition(
                preserveState = true, lastFiredAt = rule.lastFiredAt
            )
        } else if (permanent) {
            // Permanent config error: give up this slot cleanly.
            val (next, effective) = repository.computeNextFire(rule, LocalDateTime.now())
            if (next == null || effective == null) {
                com.luxxcas.tickhub.repository.DispatchTransition(completed = true, lastFiredAt = System.currentTimeMillis())
            } else com.luxxcas.tickhub.repository.DispatchTransition(
                nextFireAt = RuleEngine.toEpochMillis(next), effectiveFireAt = effective,
                lastFiredAt = System.currentTimeMillis(),
                retryAt = null, retryPlannedAt = null, retryFailedWfIds = emptyList()
            )
        } else {
            // Transient infra: retry without touching the dispatch FAIL budget,
            // but cap infra retries (M1) so a missing token/never-returning
            // network cannot wake the device every 15min forever.
            val infraAttempts = logs.count {
                it.ruleId == rule.id && it.plannedAt == plannedAt && it.status == TriggerStatus.SKIPPED
            }
            if (!DispatchPolicy.shouldRetryInfra(infraAttempts)) {
                AppLogger.w("Engine", "rule=${rule.id.take(8)} slot=$plannedAt infra retries exhausted ($infraAttempts) -> advance")
                val (next, effective) = repository.computeNextFire(rule, LocalDateTime.now())
                if (next == null || effective == null) {
                    com.luxxcas.tickhub.repository.DispatchTransition(completed = true, lastFiredAt = System.currentTimeMillis())
                } else com.luxxcas.tickhub.repository.DispatchTransition(
                    nextFireAt = RuleEngine.toEpochMillis(next), effectiveFireAt = effective,
                    lastFiredAt = System.currentTimeMillis(),
                    retryAt = null, retryPlannedAt = null, retryFailedWfIds = emptyList()
                )
            } else com.luxxcas.tickhub.repository.DispatchTransition(
                nextFireAt = rule.nextFireAt, effectiveFireAt = rule.effectiveFireAt,
                lastFiredAt = rule.lastFiredAt,
                retryAt = System.currentTimeMillis() + RETRY_DELAY_MS,
                retryPlannedAt = plannedAt, retryFailedWfIds = rule.retryFailedWfIds
            )
        }
        val updated = repository.commitDispatchOutcome(log, false, rule.id, transition)
        updated?.let { postCommitSchedule(it, transition) }
    }

    /** Build the rule-state transition from pure decisions. Called before the
     *  atomic commit so log + rule update happen in one DataStore transaction. */
    private suspend fun buildTransition(
        rule: Rule, plannedAt: Long, allSuccess: Boolean, advance: Boolean, failedWfIds: List<Long>,
        httpCode: Int? = null, makeupSlot: Long? = null, logs: List<TriggerLog> = emptyList()
    ): com.luxxcas.tickhub.repository.DispatchTransition {
        if (allSuccess) {
            if (!advance) {
                // Manual trigger: never consume the planned slot AND never
                // write a schedule/retry snapshot taken before an in-flight
                // automatic Worker may have committed. TransitionApplier keeps
                // the latest stored values; only lastFiredAt is passed.
                return com.luxxcas.tickhub.repository.DispatchTransition(
                    preserveState = true, lastFiredAt = rule.lastFiredAt
                )
            }
            // On a makeup slot, advance from THAT slot (not "now") so the next
            // still-overdue slot is preserved for serial catch-up instead of
            // being skipped straight to a future one.
            val from = makeupSlot?.let {
                java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
            } ?: LocalDateTime.now()
            val (next, effective) = repository.computeNextFire(rule, from)
            if (next == null || effective == null) {
                AppLogger.i("Engine", "rule=${rule.id.take(8)} COMPLETED (no next fire)")
                return com.luxxcas.tickhub.repository.DispatchTransition(completed = true, lastFiredAt = System.currentTimeMillis())
            }
            val drift = (effective - RuleEngine.toEpochMillis(next)) / 60_000
            AppLogger.i("Engine", "rule=${rule.id.take(8)} next base=$next drift=${drift}min")
            return com.luxxcas.tickhub.repository.DispatchTransition(
                nextFireAt = RuleEngine.toEpochMillis(next), effectiveFireAt = effective,
                lastFiredAt = System.currentTimeMillis(),
                retryAt = null, retryPlannedAt = null, retryFailedWfIds = emptyList()
            )
        }
        // Manual trigger (advance=false) must not arm a NEW retry alarm, but
        // must also not ERASE an existing pending retry (see above).
        if (!advance) {
            // 同另外三处手动分支：只保留 lastFiredAt，绝不把取自 rule 的旧快照
            // 写回，否则会覆盖并发自动 Worker 已提交的调度/重试状态。
            return com.luxxcas.tickhub.repository.DispatchTransition(
                preserveState = true, lastFiredAt = rule.lastFiredAt
            )
        }
        // Failure: retry ONLY the failed workflows of the same slot.
        return buildRetryTransition(rule, plannedAt, failedWfIds, httpCode, logs)
    }

    /** Compute the transition that advances to the next slot (or COMPLETED). */
    private suspend fun advanceTransition(rule: Rule): com.luxxcas.tickhub.repository.DispatchTransition {
        val (next, effective) = repository.computeNextFire(rule, LocalDateTime.now())
        if (next == null || effective == null) {
            return com.luxxcas.tickhub.repository.DispatchTransition(completed = true, lastFiredAt = System.currentTimeMillis())
        }
        return com.luxxcas.tickhub.repository.DispatchTransition(
            nextFireAt = RuleEngine.toEpochMillis(next), effectiveFireAt = effective,
            lastFiredAt = System.currentTimeMillis(),
            retryAt = null, retryPlannedAt = null, retryFailedWfIds = emptyList()
        )
    }

    private suspend fun buildRetryTransition(
        rule: Rule, plannedAt: Long, failedWfIds: List<Long>, httpCode: Int? = null,
        logs: List<TriggerLog> = emptyList()
    ): com.luxxcas.tickhub.repository.DispatchTransition {
        // M2: permanent HTTP errors must not burn 5 retries over 75 minutes.
        // 401 = token revoked (needs re-login), 404/422 = bad config.
        if (httpCode == 401) {
            AppLogger.w("Engine", "rule=${rule.id.take(8)} 401 unauthorized -> cancel alarms, re-login required")
            // 清 token / UI 失效 / 通知统一由组合根注入的 onAuthExpired 处理；
            // 这里只负责让本次提交撤销闹钟，不再直接 clearSync/notify。
            onAuthExpired()
            return advanceTransition(rule).copy(cancelAlarms = true)
        }
        if (DispatchPolicy.isPermanentHttpError(httpCode)) {
            AppLogger.w("Engine", "rule=${rule.id.take(8)} permanent HTTP $httpCode -> advance")
            return advanceTransition(rule)
        }
        val failCount = logs.count {
            it.ruleId == rule.id && it.plannedAt == plannedAt && it.status == TriggerStatus.FAILED
        }
        if (!DispatchPolicy.shouldRetry(failCount)) {
            AppLogger.w("Engine", "rule=${rule.id.take(8)} slot=$plannedAt exhausted $failCount retries -> advance")
            return advanceTransition(rule)
        }
        val retryAt = System.currentTimeMillis() + RETRY_DELAY_MS
        AppLogger.i("Engine", "rule=${rule.id.take(8)} slot=$plannedAt retry #${failCount + 1} at=$retryAt failedWfs=${failedWfIds.size}")
        return com.luxxcas.tickhub.repository.DispatchTransition(
            nextFireAt = rule.nextFireAt, effectiveFireAt = rule.effectiveFireAt,
            lastFiredAt = rule.lastFiredAt,
            retryAt = retryAt, retryPlannedAt = plannedAt, retryFailedWfIds = failedWfIds
        )
    }

    /** Register the alarm from the committed rule state. */
    private fun postCommitSchedule(
        updated: Rule, transition: com.luxxcas.tickhub.repository.DispatchTransition
    ) {
        // 授权失效（401）等场景：本次提交只撤闹钟，绝不再挂任何重试/普通槽。
        if (transition.cancelAlarms) {
            alarmScheduler.cancel(updated.id)
            return
        }
        rescheduleFromCommitted(updated)
    }

    /** Re-arm from the COMMITTED rule (never the stale input snapshot). Shared
     *  by the normal post-commit path and the "exception after commit" recovery. */
    private fun rescheduleFromCommitted(updated: Rule) {
        // C-1: any non-ENABLED rule (DISABLED/COMPLETED) must have NO alarm,
        // including a retry — check this BEFORE the retry branch.
        if (updated.status != RuleStatus.ENABLED) {
            alarmScheduler.cancel(updated.id)
            return
        }
        // Read retry state from the COMMITTED rule, not from the transition:
        // a manual trigger with preserveState must not overwrite a retry alarm
        // armed by a concurrent automatic Worker.
        if (updated.retryAt != null && updated.retryPlannedAt != null) {
            alarmScheduler.scheduleRetry(updated.id, updated.workflowName, updated.retryAt, updated.retryPlannedAt)
            return
        }
        scheduleAt(updated, updated.effectiveFireAt ?: updated.nextFireAt ?: return)
    }

    /** Called when execute() throws unexpectedly: log the failure and use the
     *  same persisted retry path so the slot is not silently lost. */
    suspend fun handleException(ruleId: String, plannedAt: Long, isMakeup: Boolean, advance: Boolean, e: Exception) {
        // 与 executeImpl 一样使用单次快照，异常路径也不再多次全量读 DataStore。
        val snap = repository.readDispatchSnapshot()
        val rule = snap.rules.firstOrNull { it.id == ruleId } ?: return
        // If the outcome was already committed (log+rule) before the exception
        // (e.g. tracker enqueue failed), do NOT re-dispatch — that would be a
        // duplicate check-in. The atomic commit guarantees consistency already.
        val alreadyCommitted = snap.logs.any {
            it.ruleId == ruleId && it.plannedAt == plannedAt &&
                (it.status == TriggerStatus.SUCCESS || it.status == TriggerStatus.MAKEUP)
        }
        if (alreadyCommitted) {
            AppLogger.w("Engine", "exception after committed success, restore alarm only rule=${ruleId.take(8)}")
            // 同槽已提交：不能再写 FAILED 日志或重新 dispatch（会重复签到），
            // 但异常可能正好发生在 re-arm 之前，必须从最新提交态恢复闹钟。
            rescheduleFromCommitted(rule)
            return
        }
        val log = com.luxxcas.tickhub.data.TriggerLog(
            id = java.util.UUID.randomUUID().toString(), ruleId = ruleId,
            workflowName = rule.workflowName, workflowNames = rule.workflowNames,
            repoFullName = rule.repoFullName, plannedAt = plannedAt,
            firedAt = System.currentTimeMillis(), status = TriggerStatus.FAILED,
            errorMessage = "执行异常：${e.message}", errorKey = "执行异常：{0}",
            errorArgs = listOf(e.message.orEmpty()), isMakeup = isMakeup, isManual = !advance
        )
        // Manual trigger must not arm a background retry alarm or overwrite a
        // concurrently committed schedule/retry state.
        val transition = if (!advance) {
            com.luxxcas.tickhub.repository.DispatchTransition(
                preserveState = true, lastFiredAt = rule.lastFiredAt
            )
        } else {
            // 若异常正是已持久化重试的同一槽，且已保存失败子集，沿用该子集，
            // 避免传空让 retryWorkflowSubset 回退全量、重复 dispatch 已成功的工作流。
            // 否则（新槽 / 无子集）传当前规则的全部 workflowIds，让本槽重试完整集合。
            val subset = if (rule.retryPlannedAt == plannedAt && rule.retryFailedWfIds.isNotEmpty())
                rule.retryFailedWfIds
            else
                rule.resolvedWorkflowIds()
            buildRetryTransition(rule, plannedAt, subset, logs = snap.logs)
        }
        val updated = repository.commitDispatchOutcome(log, false, ruleId, transition)
        updated?.let { postCommitSchedule(it, transition) }
    }

    /** Schedule at the effective (drifted) time, but keep logs keyed to the base slot. */
    private fun scheduleAt(rule: Rule, effectiveAt: Long) {
        val baseSlot = rule.nextFireAt ?: effectiveAt
        alarmScheduler.scheduleWithSlot(rule, triggerAt = effectiveAt, plannedAt = baseSlot)
    }

    /** Wait for an available network connection, up to timeoutMinutes. */
    private suspend fun waitForNetwork(timeoutMinutes: Int): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (hasNetwork(cm)) return true

        val timeoutMs = timeoutMinutes * 60_000L
        return suspendCancellableCoroutine<Boolean> { cont ->
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            var callback: ConnectivityManager.NetworkCallback? = null
            var timeoutRunnable: Runnable? = null
            var finished = false
            fun finish(result: Boolean) {
                if (finished) return
                finished = true
                timeoutRunnable?.let { handler.removeCallbacks(it) }
                callback?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
                if (cont.isActive) cont.resume(result)
            }
            callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = finish(true)
            }
            timeoutRunnable = Runnable { finish(false) }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            try {
                cm.registerNetworkCallback(request, callback!!)
            } catch (e: Exception) {
                finish(false)
                return@suspendCancellableCoroutine
            }
            handler.postDelayed(timeoutRunnable!!, timeoutMs)
            cont.invokeOnCancellation { finish(false) }
        }
    }

    private fun hasNetwork(cm: ConnectivityManager): Boolean {
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val transportOk = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        // Don't require VALIDATED: VPN / CGNAT / some ROMs report INTERNET with
        // a working route but never set VALIDATED. Waiting the full 3-min
        // timeout in that state caused missed check-ins. Let the HTTP result
        // decide — a captive portal fails fast and goes through the SKIPPED
        // (non-budget-consuming) infra retry path.
        return hasInternet && transportOk
    }

    /** Acquire a partial wake lock for the given duration (caller must release). */
    fun acquireWakeLock(tag: String, timeoutMs: Long = 15 * 60_000L): PowerManager.WakeLock? {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TickHub::$tag").apply {
            setReferenceCounted(false)
            acquire(timeoutMs)
        }
    }
}
