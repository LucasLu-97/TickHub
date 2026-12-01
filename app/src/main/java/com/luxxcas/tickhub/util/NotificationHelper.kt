package com.luxxcas.tickhub.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.luxxcas.tickhub.R

/** Posts a simple completion notification for tracked workflow runs. */
object NotificationHelper {
    // 普通结果保持默认重要性；登录失效/执行失败走高重要性渠道，确保能提醒到用户
    private const val CHANNEL_RESULT_ID = "tickhub_run_result"
    private const val CHANNEL_ALERT_ID = "tickhub_alert"
    private val RESULT_CHANNEL_NAME get() = L10n.tNow("触发结果通知")
    private val ALERT_CHANNEL_NAME get() = L10n.tNow("重要提醒")
    private const val NOTIF_ID_BASE = 1_000_000
    // Clock blue from the launcher icon; tints the monochrome small icon.
    private const val ACCENT_COLOR = 0xFF58A6FF.toInt()

    @Volatile
    private var launchIntentFactory: ((Context) -> PendingIntent)? = null

    /** UI 层注入启动 Intent 工厂；util 层不再反向依赖 Activity。 */
    fun configure(launchIntentFactory: (Context) -> PendingIntent) {
        this.launchIntentFactory = launchIntentFactory
    }

    /** Tap a notification to return to the app (with a clean back stack). */
    private fun contentIntent(context: Context): PendingIntent {
        val factory = launchIntentFactory
        if (factory != null) {
            val pi = runCatching { factory(context) }.getOrNull()
            if (pi != null) return pi
        }
        // 未配置（或工厂失败）时回退到系统 launcher intent，功能不缺失。
        return fallbackContentIntent(context)
    }

    private fun fallbackContentIntent(context: Context): PendingIntent {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getActivity(context, 0, intent, flags)
    }

    private fun ensureChannel(context: Context, alert: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val id = if (alert) CHANNEL_ALERT_ID else CHANNEL_RESULT_ID
            val name = if (alert) ALERT_CHANNEL_NAME else RESULT_CHANNEL_NAME
            val desc = if (alert) L10n.tNow("登录失效或执行失败等重要提醒")
                       else L10n.tNow("工作流触发执行完成后的普通结果通知")
            val importance = if (alert) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT
            val existing = nm.getNotificationChannel(id)
            if (existing == null) {
                nm.createNotificationChannel(
                    NotificationChannel(id, name, importance).apply { description = desc }
                )
            } else if (existing.name != name || existing.description != desc) {
                // Channel importance is immutable, but the displayed name and
                // description can follow a language change.
                existing.name = name
                existing.description = desc
                nm.createNotificationChannel(existing)
            }
        }
    }

    /** Token revoked (401) — tell the user to sign in again; tapping opens the app. */
    fun notifyAuthExpired(context: Context) {
        runCatching {
            ensureChannel(context, alert = true)
            val nm = context.getSystemService(NotificationManager::class.java)
            val notif = NotificationCompat.Builder(context, CHANNEL_ALERT_ID)
                .setSmallIcon(R.drawable.ic_notif_small)
                .setColor(ACCENT_COLOR)
                .setContentIntent(contentIntent(context))
                .setContentTitle(L10n.tNow("TickHub · 登录已失效"))
                .setContentText(L10n.tNow("请重新登录以恢复定时触发"))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(2_000_003, notif)
        }
    }

    /** One-time ordinary notification when exact-alarm permission is missing. */
    fun notifyExactAlarmNeeded(context: Context) {
        runCatching {
            ensureChannel(context, alert = false)
            val nm = context.getSystemService(NotificationManager::class.java)
            val notif = NotificationCompat.Builder(context, CHANNEL_RESULT_ID)
                .setSmallIcon(R.drawable.ic_notif_small)
                .setColor(ACCENT_COLOR)
                .setContentIntent(contentIntent(context))
                .setContentTitle(L10n.tNow("TickHub · 精确闹钟未开启"))
                .setContentText(L10n.tNow("请在设置开启精确闹钟，否则定时可能延迟数分钟"))
                .setAutoCancel(true)
                .build()
            nm.notify(2_000_004, notif) // fixed id: repeated schedules overwrite, no spam
        }
    }

    /** Holiday-calendar refresh outcome. outcome: 0=fetched new data,
     *  1=already current (no fetch needed), 2=failed. Always called for a
     *  manual toggle so the user gets a definite answer. */
    fun notifyHolidayRefresh(context: Context, outcome: Int, manual: Boolean, years: List<Int> = emptyList()) {
        runCatching {
            ensureChannel(context, alert = false)
            val nm = context.getSystemService(NotificationManager::class.java)
            val (title, text) = when (outcome) {
                0 -> L10n.tNow("TickHub · 节假日数据已更新") to
                    if (manual && years.isNotEmpty()) {
                        val yearText = years.sorted().joinToString(L10n.tNow("、")) { "${it}${L10n.tNow("年")}" }
                        L10n.tFormat("手动刷新，已成功获取{0}法定日期信息", listOf(yearText))
                    } else {
                        L10n.tNow("年度自动刷新成功，已获取次年放假安排")
                    }
                1 -> L10n.tNow("TickHub · 节假日数据已是最新") to
                    L10n.tNow("无需重新下载，现有放假安排可正常使用")
                else -> L10n.tNow("TickHub · 节假日数据拉取失败") to
                    L10n.tNow("请检查网络后重试；可到设置关闭再开启节假日开关重新拉取")
            }
            val notif = NotificationCompat.Builder(context, CHANNEL_RESULT_ID)
                .setSmallIcon(R.drawable.ic_notif_small)
                .setColor(ACCENT_COLOR)
                .setContentIntent(contentIntent(context))
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(if (manual) 2_000_001 else 2_000_002, notif) // fixed ids: overwrite, no spam
        }
    }

    fun notifyResult(context: Context, idSeed: Int, title: String, message: String, success: Boolean) {
        runCatching {
            // 执行失败走高重要性渠道，成功/普通结果仍走默认渠道
            val alert = !success
            ensureChannel(context, alert = alert)
            val nm = context.getSystemService(NotificationManager::class.java)
            val notif = NotificationCompat.Builder(context, if (alert) CHANNEL_ALERT_ID else CHANNEL_RESULT_ID)
                .setSmallIcon(R.drawable.ic_notif_small)
                .setColor(ACCENT_COLOR)
                .setContentIntent(contentIntent(context))
                .setContentTitle(title)
                .setContentText(message)
                .setAutoCancel(true)
                .setPriority(if (alert) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
                .build()
            val safeSeed = (idSeed and 0x7fffffff) % 1_000_000 // avoid overflow past base
            nm.notify(NOTIF_ID_BASE + safeSeed, notif)
        }
    }
}
