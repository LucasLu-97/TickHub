package com.luxxcas.tickhub.ui
import com.luxxcas.tickhub.di.AppGraph

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.luxxcas.tickhub.data.TriggerLog
import com.luxxcas.tickhub.data.TriggerStatus
import com.luxxcas.tickhub.network.ApiResult
import com.luxxcas.tickhub.scheduler.RunTrackerWorker
import com.luxxcas.tickhub.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** 仓库页错误文案 key 的纯函数：scan/refresh 共用，保证同类错误提示一致。 */
fun repoErrorKey(error: ApiResult.Error): String? = when {
    error.isRateLimited -> "GitHub 访问频率受限，请稍后再试"
    error.isPermissionDenied -> "GitHub 访问被拒绝，请检查 Token 或仓库权限"
    error.isServerError -> "GitHub 服务暂时不可用，请稍后再试"
    else -> error.errorKey
}

/** Repo scanning, managed-workflow selection, manual trigger and repo ordering. */
class RepoViewModel(app: Application) : AndroidViewModel(app) {

    private val c = AppGraph.get(app)

    // Scan and pull-to-refresh both do read-rules -> network -> write-rules and
    // cancel removed rules; interleaving could cancel a still-valid alarm.
    private val scanBusy = AtomicBoolean(false)
    private val manualTriggerBusy = ConcurrentHashMap<String, AtomicBoolean>()

    val repo: StateFlow<RepoUiState> get() = c.repo
    val refreshing: StateFlow<Boolean> get() = c.refreshing
    val snapshot get() = c.snapshot
    val loggedInUser get() = c.loggedInUser
    val avatarUrl get() = c.avatarUrl
    val orders get() = c.orders

    fun scanRepos() {
        // 与 refreshProfile 双向互斥：refresh 期间不启动 scan。
        if (c.refreshing.value) return
        val token = c.tokenStore.getToken()
        if (token == null) {
            c.authState.setRepo(RepoUiState(errorKey = "未登录"))
            return
        }
        if (!scanBusy.compareAndSet(false, true)) return
        c.authState.setRepo(RepoUiState(scanning = true, messageKey = "正在扫描仓库与工作流…"))
        viewModelScope.launch {
            try {
            val before = c.repository.getRulesOnce().map { it.id }.toSet()
            val result = c.repository.scan(token)
            val after = c.repository.getRulesOnce().map { it.id }.toSet()
            val removed = before - after
            removed.forEach { c.alarmScheduler.cancel(it) } // no stale alarm for deleted workflows

            when (result) {
                is ApiResult.Error -> {
                    if (result.isUnauthorized) {
                        c.invalidateSession(SessionReason.TOKEN_REVOKED)
                    } else {
                        val key = repoErrorKey(result)
                        c.authState.setRepo(RepoUiState(
                            errorKey = key,
                            errorArgs = if (key == result.errorKey) result.errorArgs else emptyList(),
                            error = if (key == null) result.message else null
                        ))
                    }
                }
                is ApiResult.Success -> {
                    // Combine both facts in one message — don't let rule cleanup
                    // hide "N repos failed to read" (or vice versa).
                    val state = when {
                        result.data > 0 && removed.isNotEmpty() -> RepoUiState(
                            messageKey = "扫描完成，删除 {0} 条关联规则，{1} 个仓库读取失败",
                            messageArgs = listOf("${removed.size}", "${result.data}")
                        )
                        result.data > 0 -> RepoUiState(
                            messageKey = "扫描完成，{0} 个仓库的工作流读取失败",
                            messageArgs = listOf("${result.data}")
                        )
                        removed.isNotEmpty() -> RepoUiState(
                            messageKey = "扫描完成，已删除 {0} 条关联规则",
                            messageArgs = listOf("${removed.size}")
                        )
                        else -> RepoUiState(messageKey = "扫描完成")
                    }
                    c.authState.setRepo(state)
                }
            }
            } catch (e: CancellationException) {
                throw e // ViewModel 销毁/新扫描取消：不能把取消误写成扫描失败
            } catch (e: Exception) {
                AppLogger.e("Repo", "scan repos failed")
                c.authState.setRepo(RepoUiState(error = "扫描失败：${e.message}"))
            } finally {
                // 异常路径也必须复位 scanning，否则按钮永久停在“扫描中”。
                c.authState.updateRepo { it.copy(scanning = false) }
                scanBusy.set(false)
            }
        }
    }

    /** Pull-to-refresh: refresh avatar + managed repos only, no full scan. */
    fun refreshProfile() {
        if (c.refreshing.value || scanBusy.get()) return
        val token = c.tokenStore.getToken() ?: return
        c.authState.setRefreshing(true)
        viewModelScope.launch {
            try {
                val before = c.repository.getRulesOnce().map { it.id }.toSet()
                val result = c.repository.refreshManaged(token)
                val after = c.repository.getRulesOnce().map { it.id }.toSet()
                (before - after).forEach { c.alarmScheduler.cancel(it) }
                if (result is ApiResult.Success) {
                    // 成功态独占屏幕：上次失败的错误提示不能有残留。
                    c.authState.updateRepo {
                        it.copy(
                            error = null, errorKey = null, errorArgs = emptyList(),
                            message = null, messageKey = null, messageArgs = emptyList()
                        )
                    }
                }
                if (result is ApiResult.Error) {
                    // 失败态独占屏幕：清掉上次成功留下的消息，避免成功/错误同屏。
                    c.authState.updateRepo { it.copy(message = null, messageKey = null, messageArgs = emptyList()) }
                    if (result.isUnauthorized) {
                        c.invalidateSession(SessionReason.TOKEN_REVOKED) // re-authorize; rules are preserved
                    } else {
                        val key = repoErrorKey(result)
                        c.authState.updateRepo {
                            it.copy(
                                errorKey = key,
                                errorArgs = if (key == result.errorKey) result.errorArgs else emptyList(),
                                error = if (key == null) result.message else null
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("Repo", "refresh profile failed")
                c.authState.updateRepo {
                    it.copy(
                        message = null, messageKey = null, messageArgs = emptyList(),
                        error = "刷新失败：${e.message}", errorKey = null, errorArgs = emptyList()
                    )
                }
            } finally {
                c.authState.setRefreshing(false)
            }
        }
    }

    /** Unchecking a workflow/repo drops its rules in Repository; cancel the
     *  corresponding alarms so a stale alarm cannot fire a ghost FAILED log,
     *  and TELL THE USER how many rules were removed (silent data loss was a
     *  top complaint in the audit). */
    private suspend fun cancelAlarmsForRemovedRules(change: suspend () -> Unit) {
        val before = c.repository.getRulesOnce().map { it.id }.toSet()
        change()
        val after = c.repository.getRulesOnce().map { it.id }.toSet()
        val removed = before - after
        removed.forEach { c.alarmScheduler.cancel(it) }
        if (removed.isNotEmpty()) {
            AppLogger.w("Repo", "removed ${removed.size} rule(s) with unchecked workflow/repo")
            c.authState.updateRepo {
                it.copy(
                    messageKey = "已删除 {0} 条关联规则",
                    messageArgs = listOf(removed.size.toString())
                )
            }
        }
    }

    fun toggleWorkflow(id: Long, selected: Boolean) {
        viewModelScope.launch {
            if (selected) c.repository.setSelected(id, true)
            else cancelAlarmsForRemovedRules { c.repository.setSelected(id, false) }
        }
    }

    fun toggleManaged(repoId: Long, managed: Boolean) {
        viewModelScope.launch {
            if (managed) c.repository.setManaged(repoId, true)
            else cancelAlarmsForRemovedRules { c.repository.setManaged(repoId, false) }
        }
    }

    fun removeRepo(repoId: Long) {
        viewModelScope.launch { cancelAlarmsForRemovedRules { c.repository.removeRepo(repoId) } }
    }

    fun saveOrder(kind: String, ids: List<String>) {
        c.settings.saveOrder(kind, ids)
    }

    suspend fun readOrder(kind: String): List<String> = c.orders.value[kind] ?: c.repository.readOrder(kind)

    fun <T> applyOrder(list: List<T>, order: List<String>, idOf: (T) -> String): List<T> =
        c.repository.applyOrder(list, order, idOf)

    /** Manually trigger a single workflow directly (not via a rule). */
    fun triggerWorkflowNow(repoFullName: String, workflowId: Long, workflowName: String) {
        val key = "$repoFullName/$workflowId"
        val busy = manualTriggerBusy.computeIfAbsent(key) { AtomicBoolean(false) }
        // Double-tapping confirm must not fire two real workflow_dispatch calls.
        if (!busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
            val token = c.tokenStore.getToken()
            if (token == null) {
                c.authState.updateRepo {
                    it.copy(
                        message = null, messageKey = null, messageArgs = emptyList(),
                        errorKey = "未登录", errorArgs = emptyList(), error = null
                    )
                }
                return@launch
            }
            val parts = repoFullName.split("/")
            if (parts.size != 2) {
                c.authState.updateRepo {
                    it.copy(
                        message = null, messageKey = null, messageArgs = emptyList(),
                        errorKey = "仓库名无效：{0}", errorArgs = listOf(repoFullName), error = null
                    )
                }
                return@launch
            }
            val ref = c.repository.getSnapshotOnce().repos.firstOrNull { it.fullName == repoFullName }?.defaultBranch?.takeIf { it.isNotBlank() } ?: "main"
            when (val result = c.api.dispatchWorkflow(token, parts[0], parts[1], workflowId, ref)) {
                is ApiResult.Success -> {
                    AppLogger.i("Manual", "trigger OK wf=$workflowName")
                    // Honour the same power switch as rule triggers: turning off
                    // "result notification" also skips the ~5h tracking chain.
                    val track = c.repository.isRunTrackingEnabledOnce()
                    val logId = java.util.UUID.randomUUID().toString()
                    val now = System.currentTimeMillis()
                    c.repository.addLog(
                        TriggerLog(
                            id = logId,
                            ruleId = AppGraph.MANUAL_RULE_ID,
                            workflowName = workflowName,
                            workflowNames = listOf(workflowName),
                            repoFullName = repoFullName,
                            plannedAt = now,
                            firedAt = now,
                            status = TriggerStatus.SUCCESS,
                            httpCode = result.data,
                            tracking = track,
                            trackWorkflowIds = listOf(workflowId)
                        )
                    )
                    if (track) {
                        // Same real-duration tracking as rule triggers, so the
                        // history card shows a live timer until the run completes.
                        RunTrackerWorker.enqueue(getApplication(), logId, AppGraph.MANUAL_RULE_ID)
                    }
                }
                is ApiResult.Error -> {
                    if (result.isUnauthorized) {
                        // Keep the UI in sync like every other 401 path (scan,
                        // refresh, scheduler) — otherwise it still says "logged in"
                        // with a dead token until the next scan/refresh.
                        c.invalidateSession(SessionReason.TOKEN_REVOKED)
                    }
                    AppLogger.e("Manual", "trigger FAILED wf=$workflowName key=${result.errorKey ?: "unknown"}")
                    // User-visible feedback + persisted failure record (was silent).
                    c.repository.addLog(
                        TriggerLog(
                            id = java.util.UUID.randomUUID().toString(),
                            ruleId = AppGraph.MANUAL_RULE_ID,
                            workflowName = workflowName, workflowNames = listOf(workflowName),
                            repoFullName = repoFullName, plannedAt = System.currentTimeMillis(),
                            firedAt = System.currentTimeMillis(), status = TriggerStatus.FAILED,
                            httpCode = result.code, errorMessage = result.message,
                            errorKey = "手动触发失败：{0}", errorArgs = listOf(result.message)
                        )
                    )
                    c.authState.updateRepo {
                        it.copy(errorKey = "手动触发失败：{0}", errorArgs = listOf(result.message), error = null)
                    }
                }
            }
            } finally {
                busy.set(false)
            }
        }
    }
}
