package com.luxxcas.tickhub.repository

/**
 * Target rule state to apply ATOMICALLY together with an outcome log.
 * Computed by DispatchEngine (pure decisions), applied by AppRepository inside a
 * single dataStore.edit — so a process kill can never leave "log written but
 * rule not advanced" (which stranded slots forever) or a stale-object overwrite.
 */
data class DispatchTransition(
    val completed: Boolean = false,
    /** Manual triggers: touch only lastFiredAt. Never write a schedule/retry
     *  snapshot taken before an in-flight automatic Worker commits. */
    val preserveState: Boolean = false,
    /** 401 等授权失效场景：提交后只撤闹钟，不再注册任何重试/普通槽。 */
    val cancelAlarms: Boolean = false,
    val nextFireAt: Long? = null,
    val effectiveFireAt: Long? = null,
    val lastFiredAt: Long? = null,
    val retryAt: Long? = null,
    val retryPlannedAt: Long? = null,
    val retryFailedWfIds: List<Long> = emptyList()
)
