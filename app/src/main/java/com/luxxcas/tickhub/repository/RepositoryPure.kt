package com.luxxcas.tickhub.repository

import com.luxxcas.tickhub.data.RepoItem
import com.luxxcas.tickhub.data.Rule
import com.luxxcas.tickhub.data.TriggerLog

/**
 * 仓库里的无副作用数据变换：不碰 DataStore / Context / 时钟，
 * 便于在 JVM 单元测试里直接验证边界条件。
 */
object RepositoryPure {

    private const val LOG_CAP = 200
    private const val EXTRA_TRACKING_CAP = 10
    private const val TRACKING_TTL_MS = 24 * 60 * 60_000L

    /** 按保存的 id 顺序排列，新项追加到末尾，不在当前列表里的 id 自动忽略。 */
    fun <T> applyOrder(list: List<T>, order: List<String>, idOf: (T) -> String): List<T> {
        if (order.isEmpty()) return list
        val byId = list.associateBy(idOf)
        val head = order.mapNotNull { byId[it] }
        val tail = list.filter { idOf(it) !in order.toSet() }
        return head + tail
    }

    /**
     * 只保留最新 200 条；仍在执行 tracking 的日志额外保留最多 10 条。
     * 超过 24h 的 tracking 视为卡死，强制关闭以免 permanent spinner。
     */
    fun trimLogs(current: List<TriggerLog>, now: Long): List<TriggerLog> {
        val cutoff = now - TRACKING_TTL_MS
        val normalized = current.map {
            if (it.tracking && (it.firedAt ?: 0L) < cutoff) it.copy(tracking = false) else it
        }
        val kept = normalized.take(LOG_CAP).toMutableList()
        // Keep only recent tracking logs beyond the cap, in newest-first order.
        val extra = normalized.drop(LOG_CAP)
            .filter { it.tracking }
            .sortedByDescending { it.firedAt }
            .take(EXTRA_TRACKING_CAP)
        kept.addAll(extra)
        return kept
    }

    /**
     * 仓库改名后 GitHub id 不变但 full_name 变了：按 repoId 同步规则的
     * repoFullName，否则规则会一直 dispatch 到旧路径。
     * 不在这里打日志：私有仓库全名属于敏感信息，且日志是副作用。
     */
    fun syncRuleRepoNames(rules: List<Rule>, repos: List<RepoItem>): List<Rule> {
        val fullNameById = repos.associateBy { it.id }.mapValues { it.value.fullName }
        return rules.map { rule ->
            val fresh = fullNameById[rule.repoId]
            if (!fresh.isNullOrBlank() && fresh != rule.repoFullName) {
                rule.copy(repoFullName = fresh)
            } else rule
        }
    }
}
