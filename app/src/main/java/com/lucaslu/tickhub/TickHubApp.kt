package com.lucaslu.tickhub

import android.app.Application
import com.lucaslu.tickhub.util.AppLogger
import com.lucaslu.tickhub.util.L10n
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class TickHubApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Load language synchronously at process start so background entries
        // (alarm Worker / receiver / BootReceiver) also get the correct locale —
        // not just when the user opens an Activity.
        runBlocking {
            L10n.load(this@TickHubApp)
            // Sync the opt-in debug log at process start, NOT only when the UI
            // graph is built — a background-only cold start (alarm/boot/worker)
            // never constructs SettingsState, so without this the switch would
            // silently fail in exactly the scenario it is needed for.
            // Defensive: a corrupt/unreadable preferences file must never crash
            // Application.onCreate (that would kill ALL scheduled check-ins).
            AppLogger.enabled = runCatching {
                com.lucaslu.tickhub.di.AppServices.get(this@TickHubApp)
                    .repository.debugLogEnabled.first()
            }.getOrDefault(false)
        }
        AppLogger.init(this)
        AppLogger.i("App", "TickHub started, version=${packageManager.getPackageInfo(packageName, 0).versionName}, lang=${L10n.lang.value.code}")
    }
}
