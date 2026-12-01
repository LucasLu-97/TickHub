package com.luxxcas.tickhub.di

import android.app.Application
import com.luxxcas.tickhub.data.TokenStore
import com.luxxcas.tickhub.network.GitHubApi
import com.luxxcas.tickhub.repository.AppRepository
import com.luxxcas.tickhub.scheduler.AlarmScheduler
import com.luxxcas.tickhub.scheduler.DispatchEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-wide infrastructure container (no UI state, no runBlocking). Both the
 * UI composition root [AppGraph] and background entry points (BootReceiver,
 * WorkManager workers) obtain the SAME instances from here, so a background
 * worker no longer hand-builds its own dependency graph.
 *
 * Kept separate from [AppGraph] on purpose: boot/worker code must not pay for
 * UI-state initialization just to get a repository or an alarm scheduler.
 */
object AppServices {
    class Container(val app: Application) {
        // 全进程唯一的协程作用域：AppGraph / SettingsState / AppUseCases 共用。
        // SupervisorJob 保证单个子任务失败不会取消整棵作用域；Main.immediate
        // 让 UI 状态更新同步执行，减少一帧延迟。
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        // Auth-expired listener registered by the UI composition root. Kept as a
        // plain callback so the scheduler layer never depends on di/ui classes.
        // Volatile: registered on Main, invoked from background dispatch threads.
        @Volatile
        var authExpiredListener: () -> Unit = {}

        val api = GitHubApi()
        // 重字段按需初始化：BootReceiver/Worker 只取其一时不支付 Keystore、
        // Room/DataStore 与 AlarmManager 的构造成本；appScope 保持立即创建。
        val tokenStore by lazy { TokenStore(app) }
        val repository by lazy { AppRepository(app, api) }
        val alarmScheduler by lazy { AlarmScheduler(app) }
        // Single engine for both UI and background, built from the shared
        // dependencies above (no hand-built duplicates inside the engine).
        // 401 invokes the registered listener — no-op until the UI registers one.
        val dispatchEngine by lazy {
            DispatchEngine(
                app,
                onAuthExpired = { authExpiredListener() },
                api = api,
                tokenStore = tokenStore,
                repository = repository,
                alarmScheduler = alarmScheduler
            )
        }
    }

    @Volatile
    private var instance: Container? = null

    fun get(app: Application): Container = instance ?: synchronized(this) {
        instance ?: Container(app).also { instance = it }
    }
}
