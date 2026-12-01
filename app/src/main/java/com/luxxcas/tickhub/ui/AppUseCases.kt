package com.luxxcas.tickhub.ui

import android.app.Application
import androidx.work.WorkManager
import com.luxxcas.tickhub.data.TokenStore
import com.luxxcas.tickhub.repository.AppRepository
import com.luxxcas.tickhub.scheduler.AlarmScheduler
import com.luxxcas.tickhub.scheduler.RunTrackerWorker
import com.luxxcas.tickhub.util.AppLogger
import com.luxxcas.tickhub.util.L10n
import com.luxxcas.tickhub.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 会话失效原因：决定清理范围与是否通知用户。 */
enum class SessionReason { TOKEN_REVOKED, USER_LOGOUT }

/**
 * Cross-cutting business actions that were previously embedded in AppContainer.
 * Each is a single authoritative implementation reusable from any ViewModel.
 */
class AppUseCases(
    private val app: Application,
    private val repository: AppRepository,
    private val tokenStore: TokenStore,
    private val alarmScheduler: AlarmScheduler,
    private val scope: CoroutineScope,
    private val authState: AuthState
) {
    /**
     * 统一的会话失效入口：先在主线程复位登录态，保证后续 UI 操作立刻拿不到旧 token；
     * 阻塞的 Keystore/DataStore IO 放到 IO 线程，避免点击时卡主线程。
     * 两种原因都会先取消旧账号的全部规则闹钟与 dispatch/track Work，再清 token；
     * TOKEN_REVOKED 只发通知（用户数据保留，重登同账号可续用）；
     * USER_LOGOUT 额外清空用户数据。
     */
    fun invalidateSession(reason: SessionReason) {
        authState.setLogin(LoginUiState(
            errorKey = if (reason == SessionReason.TOKEN_REVOKED) "请重新登录以恢复定时触发" else null
        ))
        scope.launch(Dispatchers.IO) {
            // 先停掉所有会继续用旧 token 的后台任务，再清 token，避免失效窗口内再次触发。
            repository.getRulesOnce().forEach { alarmScheduler.cancel(it.id) }
            RunTrackerWorker.cancelAll(app)
            WorkManager.getInstance(app).cancelAllWorkByTag("tickhub_dispatch_all")
            tokenStore.clearSync() // commit() off-main; token gone before any data wipe
            if (reason == SessionReason.TOKEN_REVOKED) {
                NotificationHelper.notifyAuthExpired(app)
                AppLogger.w("Auth", "session invalidated: token revoked")
            } else {
                repository.clearAllUserData()
                // Drop the previous account's cached avatar from disk too, so a
                // later login cannot briefly show the old picture.
                AvatarCache.clearDisk(app)
                AppLogger.clear() // logs may contain username / private repo names
            }
        }
    }

    /** Sign out: flip UI state immediately, then do all disk/Keystore IO off-main. */
    fun logout() = invalidateSession(SessionReason.USER_LOGOUT)

    /** Single language switch implementation (was duplicated in two ViewModels). */
    fun setLanguage(lang: L10n.Lang) {
        scope.launch { L10n.set(app, lang) }
    }
}
