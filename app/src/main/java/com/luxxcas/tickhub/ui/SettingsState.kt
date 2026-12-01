package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.repository.AppRepository
import com.luxxcas.tickhub.util.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Settings state with DataStore as the SINGLE source of truth.
 *
 * 作用域由 AppServices.Container 统一提供，AppGraph / SettingsState /
 * AppUseCases 共用，避免多份 SupervisorJob 各自存活。
 * 只有 haptics / debugLog 需要常驻（非 Compose 代码读取），其余 Flow
 * 在最后一个订阅者离开 5s 后自动停止收集。
 */
class SettingsState(
    private val repository: AppRepository,
    private val scope: CoroutineScope
) {
    // 冷启动不能用 runBlocking 读 DataStore：1.0.5 把它从 TickHubApp 挪到这里，
    // 相当于把主线程阻塞原样保留。stateIn 的 initialValue 用安全默认值，
    // 真实值由 DataStore Flow 在订阅后异步回灌；haptics/debugLog 由下面的
    // 常驻 collect 校正，其他状态由 Compose 收集时回灌。
    private val initial = com.luxxcas.tickhub.repository.InitialPrefs()

    init { Haptics.enabled = initial.haptics }

    // 按需收集：最后一个订阅者离开 5s 后释放 DataStore 监听。
    val themeMode: StateFlow<Int> = repository.themeMode.stateIn(
        scope, SharingStarted.WhileSubscribed(5_000), initialValue = initial.themeMode
    )
    val orders: StateFlow<Map<String, List<String>>> = repository.orders.stateIn(
        scope, SharingStarted.WhileSubscribed(5_000), initialValue = initial.orders
    )
    val showExecutionStatus: StateFlow<Boolean> = repository.showExecutionStatus.stateIn(
        scope, SharingStarted.WhileSubscribed(5_000), initialValue = initial.showExecution
    )
    val runTracking: StateFlow<Boolean> = repository.runTrackingEnabled.stateIn(
        scope, SharingStarted.WhileSubscribed(5_000), initialValue = initial.runTracking
    )
    val holidayEnabled: StateFlow<Boolean> = repository.holidayEnabled.stateIn(
        scope, SharingStarted.WhileSubscribed(5_000), initialValue = initial.holiday
    )

    // 非 Compose 代码直接读，保持常驻。
    val hapticsEnabled: StateFlow<Boolean> = repository.hapticsEnabled.stateIn(
        scope, SharingStarted.Eagerly, initialValue = initial.haptics
    ).also { flow ->
        // Haptics is consumed from non-Compose code; keep its flag in sync.
        scope.launch { flow.collect { Haptics.enabled = it } }
    }
    val debugLogEnabled: StateFlow<Boolean> = repository.debugLogEnabled.stateIn(
        scope, SharingStarted.Eagerly, initialValue = initial.debugLog
    ).also { flow ->
        // debugLog 只由这一处 collect 写入：TickHubApp 不再直接赋值，
        // 默认 false，DataStore 读回后异步校正。
        scope.launch { flow.collect { com.luxxcas.tickhub.util.AppLogger.enabled = it } }
    }

    /** Cycle 0=light, 1=dark, 2=system. Atomic in DataStore; stateIn mirrors back. */
    fun cycleTheme() {
        scope.launch { repository.cycleThemeMode() }
    }

    fun saveOrder(kind: String, ids: List<String>) {
        scope.launch { repository.saveOrder(kind, ids) }
    }

    // ---- 调度组 / UI 组统一调用的 setter（名称必须与其调用一致）----
    fun setShowExecutionStatus(enabled: Boolean) {
        scope.launch { repository.setShowExecutionStatus(enabled) }
    }

    fun setRunTrackingEnabled(enabled: Boolean) {
        scope.launch { repository.setRunTrackingEnabled(enabled) }
    }

    fun setDebugLogEnabled(enabled: Boolean) {
        scope.launch { repository.setDebugLogEnabled(enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        scope.launch { repository.setHapticsEnabled(enabled) }
    }

    fun setHolidayEnabled(enabled: Boolean) {
        scope.launch { repository.setHolidayEnabled(enabled) }
    }

    fun setHolidayAnnualFetchYear(year: Int) {
        scope.launch { repository.setHolidayAnnualFetchYear(year) }
    }

    /** 默认 true 与调度组 `markHolidayJanFallbackDone()` 的无参调用兼容。 */
    fun markHolidayJanFallbackDone(done: Boolean = true) {
        scope.launch { repository.setHolidayJanFallbackDone(done) }
    }

    fun setSavedTimezone(timezone: String) {
        scope.launch { repository.setSavedTimezone(timezone) }
    }
}
