package com.luxxcas.tickhub

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.luxxcas.tickhub.di.AppServices
import com.luxxcas.tickhub.ui.MainActivity
import com.luxxcas.tickhub.util.AppLogger
import com.luxxcas.tickhub.util.L10n
import com.luxxcas.tickhub.util.NotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TickHubApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 语言加载放到统一 appScope 的 IO 线程：不再 runBlocking 阻塞进程启动。
        AppServices.get(this).appScope.launch(Dispatchers.IO) {
            runCatching { L10n.load(this@TickHubApp) }
        }

        // debugLog 保持默认 false；真正的开关值只由 SettingsState 的 collect
        // 异步校正并写入 AppLogger.enabled，这里不再直接赋值。

        // 通知栏的启动 Intent 由 UI 组提供的工厂注入，util 层不反向依赖 Activity。
        NotificationHelper.configure { context: Context ->
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            PendingIntent.getActivity(context, 0, intent, flags)
        }

        AppLogger.init(this)
        AppLogger.i("App", "TickHub started, version=${packageManager.getPackageInfo(packageName, 0).versionName}, lang=${L10n.lang.value.code}")
    }
}
