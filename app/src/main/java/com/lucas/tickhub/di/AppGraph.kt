package com.lucas.tickhub.di

import android.app.Application
import com.lucas.tickhub.scheduler.DispatchEngine
import com.lucas.tickhub.ui.AppUseCases
import com.lucas.tickhub.ui.AuthState
import com.lucas.tickhub.ui.LoginUiState
import com.lucas.tickhub.ui.RepoUiState
import com.lucas.tickhub.ui.SettingsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted

/**
 * Process-wide dependency graph (composition root). Infrastructure is created
 * once; UI state and business actions live in dedicated holders/use cases
 * (AuthState, SettingsState, AppUseCases) — this class only wires them and
 * exposes a thin facade so ViewModel call sites stay simple.
 *
 * No business logic lives here.
 */
class AppGraph private constructor(val app: Application) {

    // Reuse the process-wide infrastructure container so the UI and background
    // entry points share the exact same instances (no hand-built duplicates).
    private val services = AppServices.get(app)
    val api get() = services.api
    val tokenStore get() = services.tokenStore
    val repository get() = services.repository
    val alarmScheduler get() = services.alarmScheduler
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val authState = AuthState(tokenStore)
    // Register UI-state sync on the shared engine: a 401 from ANY dispatch
    // (UI or background Worker) reflects immediately, with no reverse dependency.
    init { services.authExpiredListener = { authState.updateLogin { LoginUiState() } } }
    val dispatchEngine get() = services.dispatchEngine
    private val settings = SettingsState(repository)
    private val useCases = AppUseCases(app, repository, tokenStore, alarmScheduler, scope, authState)

    // Ephemeral UI state
    val login: StateFlow<LoginUiState> get() = authState.login
    val repo: StateFlow<RepoUiState> get() = authState.repo
    val refreshing: StateFlow<Boolean> get() = authState.refreshing
    fun setLogin(value: LoginUiState) = authState.setLogin(value)
    fun updateLogin(t: (LoginUiState) -> LoginUiState) = authState.updateLogin(t)
    fun setRepo(value: RepoUiState) = authState.setRepo(value)
    fun updateRepo(t: (RepoUiState) -> RepoUiState) = authState.updateRepo(t)
    fun setRefreshing(value: Boolean) = authState.setRefreshing(value)

    // Settings state (DataStore single source of truth via stateIn)
    val themeMode: StateFlow<Int> get() = settings.themeMode
    val orders: StateFlow<Map<String, List<String>>> get() = settings.orders
    val showExecutionStatusFlow: StateFlow<Boolean> get() = settings.showExecutionStatus
    val runTrackingFlow: StateFlow<Boolean> get() = settings.runTracking
    val hapticsFlow: StateFlow<Boolean> get() = settings.hapticsEnabled
    val holidayEnabledFlow: StateFlow<Boolean> get() = settings.holidayEnabled
    val debugLogFlow: StateFlow<Boolean> get() = settings.debugLogEnabled

    fun cycleTheme() = settings.cycleTheme()
    fun saveOrder(kind: String, ids: List<String>) = settings.saveOrder(kind, ids)

    // Cross-cutting business actions
    fun logout() = useCases.logout()
    fun setLanguage(lang: com.lucas.tickhub.util.L10n.Lang) = useCases.setLanguage(lang)

    // Repository-backed observable data. DataStore is a cold Flow: convert it
    // with a plain stateIn and an empty initial value so cold start never blocks
    // the main thread. A brief empty first frame beats an ANR risk.
    private fun <T> kotlinx.coroutines.flow.Flow<T>.asState(initial: T): StateFlow<T> =
        stateIn(scope, SharingStarted.Eagerly, initial)

    val snapshot: StateFlow<com.lucas.tickhub.data.ScanSnapshot> =
        repository.snapshot.asState(com.lucas.tickhub.data.ScanSnapshot())
    val rules: StateFlow<List<com.lucas.tickhub.data.Rule>> = repository.rules.asState(emptyList())
    val logs: StateFlow<List<com.lucas.tickhub.data.TriggerLog>> = repository.logs.asState(emptyList())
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
