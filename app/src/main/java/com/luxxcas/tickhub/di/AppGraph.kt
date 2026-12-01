package com.luxxcas.tickhub.di

import android.app.Application
import com.luxxcas.tickhub.ui.AppUseCases
import com.luxxcas.tickhub.ui.AuthState
import com.luxxcas.tickhub.ui.LoginUiState
import com.luxxcas.tickhub.ui.RepoUiState
import com.luxxcas.tickhub.ui.SessionReason
import com.luxxcas.tickhub.ui.SettingsState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted

/**
 * Process-wide dependency graph (composition root). Infrastructure is created
 * once in [AppServices]; UI state and business actions live in dedicated
 * holders/use cases (AuthState, SettingsState, AppUseCases).
 *
 * 这里只暴露必要对象和跨切面业务门面，不再做纯 setter 转发。
 */
class AppGraph private constructor(val app: Application) {

    private val services = AppServices.get(app)
    val api get() = services.api
    val tokenStore get() = services.tokenStore
    val repository get() = services.repository
    val alarmScheduler get() = services.alarmScheduler
    val dispatchEngine get() = services.dispatchEngine
    val appScope get() = services.appScope

    // 必要对象：ViewModel / StartupMaintenance 直接持有，避免逐方法转发。
    val authState = AuthState(tokenStore)
    val settings = SettingsState(repository, appScope)
    // 先创建统一业务门面，再注册 401 监听，监听器才能复用 invalidateSession。
    private val useCases = AppUseCases(app, repository, tokenStore, alarmScheduler, appScope, authState)

    // Register UI-state sync on the shared engine: a 401 from ANY dispatch
    // (UI or background Worker) reflects immediately, with no reverse dependency.
    init { services.authExpiredListener = { useCases.invalidateSession(SessionReason.TOKEN_REVOKED) } }

    // Ephemeral UI state
    val login: StateFlow<LoginUiState> get() = authState.login
    val repo: StateFlow<RepoUiState> get() = authState.repo
    val refreshing: StateFlow<Boolean> get() = authState.refreshing

    // Settings state (DataStore single source of truth via stateIn)
    val themeMode: StateFlow<Int> get() = settings.themeMode
    val orders: StateFlow<Map<String, List<String>>> get() = settings.orders
    val showExecutionStatusFlow: StateFlow<Boolean> get() = settings.showExecutionStatus
    val runTrackingFlow: StateFlow<Boolean> get() = settings.runTracking
    val hapticsFlow: StateFlow<Boolean> get() = settings.hapticsEnabled
    val holidayEnabledFlow: StateFlow<Boolean> get() = settings.holidayEnabled
    val debugLogFlow: StateFlow<Boolean> get() = settings.debugLogEnabled

    // Cross-cutting business actions（不是纯 setter，保留薄门面）
    /** 统一会话失效入口：两者都停调度并清 token；USER_LOGOUT 额外清数据。 */
    fun invalidateSession(reason: SessionReason) = useCases.invalidateSession(reason)
    fun logout() = useCases.logout()
    fun setLanguage(lang: com.luxxcas.tickhub.util.L10n.Lang) = useCases.setLanguage(lang)

    // Repository-backed observable data. DataStore is a cold Flow: convert it
    // with a plain stateIn and an empty initial value so cold start never blocks
    // the main thread. A brief empty first frame beats an ANR risk.
    private fun <T> kotlinx.coroutines.flow.Flow<T>.asState(initial: T): StateFlow<T> =
        stateIn(appScope, SharingStarted.WhileSubscribed(5_000), initial)

    val snapshot: StateFlow<com.luxxcas.tickhub.data.ScanSnapshot> =
        repository.snapshot.asState(com.luxxcas.tickhub.data.ScanSnapshot())
    val rules: StateFlow<List<com.luxxcas.tickhub.data.Rule>> = repository.rules.asState(emptyList())
    val logs: StateFlow<List<com.luxxcas.tickhub.data.TriggerLog>> = repository.logs.asState(emptyList())
    val loggedInUser = repository.loggedInUser
    val avatarUrl = repository.avatarUrl
    val runningExecutions = repository.runningExecutions

    companion object {
        const val MANUAL_RULE_ID = "manual" // pseudo rule id for Repos-tab triggers

        @Volatile
        private var instance: AppGraph? = null

        fun get(app: Application): AppGraph = instance ?: synchronized(this) {
            instance ?: AppGraph(app).also { instance = it }
        }
    }
}
