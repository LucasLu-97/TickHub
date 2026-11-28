package com.lucaslu.tickhub.di

import android.app.Application
import com.lucaslu.tickhub.data.TokenStore
import com.lucaslu.tickhub.network.GitHubApi
import com.lucaslu.tickhub.repository.AppRepository
import com.lucaslu.tickhub.scheduler.AlarmScheduler
import com.lucaslu.tickhub.scheduler.DispatchEngine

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
        val api = GitHubApi()
        val tokenStore = TokenStore(app)
        val repository = AppRepository(app, api)
        val alarmScheduler = AlarmScheduler(app)
        // No UI callback: background dispatch has no UI state to update.
        val dispatchEngine = DispatchEngine(app)
    }

    @Volatile
    private var instance: Container? = null

    fun get(app: Application): Container = instance ?: synchronized(this) {
        instance ?: Container(app).also { instance = it }
    }
}
