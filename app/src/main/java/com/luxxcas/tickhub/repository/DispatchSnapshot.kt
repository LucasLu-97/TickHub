package com.luxxcas.tickhub.repository

import com.luxxcas.tickhub.data.Rule
import com.luxxcas.tickhub.data.ScanSnapshot
import com.luxxcas.tickhub.data.TriggerLog

/**
 * 调度一致性快照：一次 DataStore 读取得到同源视图。
 *
 * 调度组按此 API 编写：rules / logs / snapshot / runTracking / runningStart
 * 必须来自同一次读取，避免多次 `first()` 之间规则状态漂移。
 */
data class DispatchSnapshot(
    val rules: List<Rule>,
    val logs: List<TriggerLog>,
    val snapshot: ScanSnapshot,
    val runTracking: Boolean,
    val runningStart: Long?
)
