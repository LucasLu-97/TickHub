package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.luxxcas.tickhub.util.Haptics
import com.luxxcas.tickhub.util.L10n
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SettingsScreen(vm: SettingsViewModel, onOpenLogs: (() -> Unit)? = null) {
    val context = LocalContext.current
    val themeMode by vm.themeMode.collectAsState()
    val showExec by vm.showExecutionStatusFlow.collectAsState()
    val runTrack by vm.runTrackingFlow.collectAsState()
    val haptics by vm.hapticsFlow.collectAsState()
    val debugLog by vm.debugLogFlow.collectAsState()
    val holidayEnabled by vm.holidayEnabledFlow.collectAsState()
    val updateState by vm.updateState.collectAsState()
    var resumeTick by remember { mutableIntStateOf(0) }
    var confirmLogout by remember { mutableStateOf(false) }
    var showReleaseNotes by remember { mutableStateOf(false) }
    val lifecycle = (context as? androidx.activity.ComponentActivity)?.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val pm = context.getSystemService(PowerManager::class.java)
    val batteryOptimized = remember(resumeTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm?.isIgnoringBatteryOptimizations(context.packageName) != true
        } else false
    }
    val notificationGranted = remember(resumeTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true
    }

    if (confirmLogout) {
        ConfirmDialog(
            title = t("退出登录"),
            text = t("退出登录会清除本地规则、触发历史与调试日志，且不可恢复。确定继续？"),
            confirmLabel = t("确认退出"),
            danger = true,
            onConfirm = {
                Haptics.tick(context)
                confirmLogout = false
                vm.logout()
            },
            onDismiss = { confirmLogout = false },
        )
    }

    val update = updateState
    if (showReleaseNotes && update is UpdateState.Available) {
        MessageDialog(
            title = t("发现新版本") + " " + update.release.version,
            text = update.release.notes.ifBlank { t("查看更新日志") },
            onDismiss = { showReleaseNotes = false },
        )
    }

    val scheme = MiuixTheme.colorScheme
    Scaffold(
        containerColor = scheme.background,
        topBar = {
            SmallTopAppBar(
                title = t("设置"),
                color = scheme.background,
                actions = {
                    val themeLabel = t("切换主题")
                    val themeState = when (themeMode) {
                        0 -> t("浅色")
                        1 -> t("深色")
                        else -> t("跟随系统")
                    }
                    IconButton(
                        onClick = { Haptics.tick(context); vm.cycleTheme() },
                        modifier = Modifier.semantics {
                            contentDescription = themeLabel
                            stateDescription = themeState
                        },
                    ) {
                        Text(
                            when (themeMode) {
                                0 -> "☀"
                                1 -> "☾"
                                else -> "◐"
                            },
                            style = MiuixTheme.textStyles.title2,
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 88.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Text(t("后台运行"), style = MiuixTheme.textStyles.title4)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (batteryOptimized) t("⚠ 电池优化开启，定时可能延迟") else t("✓ 已加入电池白名单"),
                    color = if (batteryOptimized) scheme.error else scheme.primary,
                    style = MiuixTheme.textStyles.body2,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    t("国产 ROM 请开启「自启动」，否则划掉后台后不会执行。"),
                    style = MiuixTheme.textStyles.footnote2,
                    color = scheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(12.dp))
                Row {
                    AppButton(
                        onClick = { Haptics.tick(context); openBatterySettings(context) },
                        modifier = Modifier.weight(1f).padding(end = 4.dp),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text(t("电池无限制"), maxLines = 1, style = MiuixTheme.textStyles.button) }
                    AppButton(
                        onClick = { Haptics.tick(context); openAppDetails(context) },
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    ) { Text(t("自启动设置"), maxLines = 1, style = MiuixTheme.textStyles.button) }
                }
            }
            Spacer(Modifier.height(16.dp))

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val alarmManager = context.getSystemService(android.app.AlarmManager::class.java)
                val canExact = remember(resumeTick) { alarmManager?.canScheduleExactAlarms() == true }
                Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                    Text(t("精确闹钟"), style = MiuixTheme.textStyles.title4)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (canExact) t("✓ 已允许精确闹钟，触发更准时") else t("⚠ 未允许精确闹钟，触发可能延迟数分钟"),
                        color = if (canExact) scheme.primary else scheme.error,
                        style = MiuixTheme.textStyles.body2,
                    )
                    if (!canExact) {
                        Spacer(Modifier.height(8.dp))
                        AppButton(
                            onClick = { Haptics.tick(context); openExactAlarmSettings(context) },
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) { Text(t("去开启精确闹钟")) }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationGranted) {
                Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                    Text(t("通知权限"), style = MiuixTheme.textStyles.title4)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        t("未允许通知，执行结果、授权过期和节假日刷新提醒都不会显示。"),
                        color = scheme.error,
                        style = MiuixTheme.textStyles.body2,
                    )
                    Spacer(Modifier.height(8.dp))
                    AppButton(
                        onClick = { Haptics.tick(context); openNotificationSettings(context) },
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text(t("去开启通知权限")) }
                }
                Spacer(Modifier.height(16.dp))
            }

            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(t("执行状态监测"), style = MiuixTheme.textStyles.title4)
                        Text(
                            t("触发时显示进度与用时，仅前台刷新"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.onSurfaceVariantSummary,
                        )
                    }
                    AppSwitch(
                        checked = showExec,
                        onCheckedChange = { vm.setShowExecutionStatus(it) },
                        description = t("执行状态监测"),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(t("执行结果通知"), style = MiuixTheme.textStyles.title4)
                        Text(
                            t("任务完成后通知成功或失败，并显示真实用时"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.onSurfaceVariantSummary,
                        )
                    }
                    AppSwitch(
                        checked = runTrack,
                        onCheckedChange = { vm.setRunTrackingEnabled(it) },
                        description = t("执行结果通知"),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(t("触感反馈"), style = MiuixTheme.textStyles.title4)
                        Text(
                            t("开关、滑动、拨轮、页面切换的短震动反馈"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.onSurfaceVariantSummary,
                        )
                    }
                    AppSwitch(
                        checked = haptics,
                        onCheckedChange = { vm.setHapticsEnabled(it) },
                        description = t("触感反馈"),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            // China-only statutory holiday calendar — directly above debug log.
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(t("中国法定节假日"), style = MiuixTheme.textStyles.title4)
                        Text(
                            t("仅中国用户需要：开启后拉取节假日数据，支持「法定工作日/节假日」周期。非中国地区不支持此周期。"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.onSurfaceVariantSummary,
                        )
                        Text(
                            t("关闭会停用法定节假日规则"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.error,
                        )
                    }
                    AppSwitch(
                        checked = holidayEnabled,
                        onCheckedChange = { vm.setHolidayEnabled(it) },
                        description = t("中国法定节假日"),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            // 开关与日志入口合并：点左侧文字区进入日志页，右侧开关独立切换。
            val openLogsLabel = t("打开调试日志")
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(
                                role = androidx.compose.ui.semantics.Role.Button,
                                onClickLabel = openLogsLabel,
                            ) { Haptics.tick(context); onOpenLogs?.invoke() }
                            .semantics { contentDescription = openLogsLabel },
                    ) {
                        Text(t("调试日志"), style = MiuixTheme.textStyles.title4)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            t("开关即入口：点此查看/导出日志；默认关闭以省电"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.onSurfaceVariantSummary,
                        )
                        Text(
                            t("日志可能包含用户名和私有仓库名，分享前请检查"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.error,
                        )
                    }
                    AppSwitch(
                        checked = debugLog,
                        onCheckedChange = { vm.setDebugLogEnabled(it) },
                        description = t("调试日志"),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Text(t("网络恢复机制"), style = MiuixTheme.textStyles.title4)
                Spacer(Modifier.height(8.dp))
                Text(
                    t("到点唤醒手机，无网络时最多等待 3 分钟，联网后立即触发，避免夜间断网漏签。"),
                    style = MiuixTheme.textStyles.footnote2,
                    color = scheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(16.dp))

            val curLang by L10n.lang.collectAsState()
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Text(t("语言"), style = MiuixTheme.textStyles.title4)
                Spacer(Modifier.height(8.dp))
                Row {
                    AppButton(
                        onClick = {
                            vm.setLanguage(L10n.Lang.ZH)
                            Haptics.tick(context)
                        },
                        enabled = curLang != L10n.Lang.ZH,
                    ) { Text("中文") }
                    Spacer(Modifier.padding(8.dp))
                    AppButton(
                        onClick = {
                            vm.setLanguage(L10n.Lang.EN)
                            Haptics.tick(context)
                        },
                        enabled = curLang != L10n.Lang.EN,
                    ) { Text("English") }
                }
            }
            Spacer(Modifier.height(16.dp))

            // About: version, update check with release notes, project link.
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Text(t("关于"), style = MiuixTheme.textStyles.title4)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        t("当前版本") + " " + com.luxxcas.tickhub.BuildConfig.VERSION_NAME,
                        style = MiuixTheme.textStyles.footnote1,
                        color = scheme.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f),
                    )
                    when (update) {
                        UpdateState.UpToDate -> Text(
                            t("已是最新版本"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.onSurfaceVariantSummary,
                        )
                        UpdateState.Failed -> Text(
                            t("检查更新失败"),
                            style = MiuixTheme.textStyles.footnote2,
                            color = scheme.error,
                        )
                        else -> Unit
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    AppButton(
                        onClick = { Haptics.tick(context); vm.checkUpdate() },
                        enabled = update !is UpdateState.Checking,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.weight(1f).padding(end = 4.dp),
                    ) {
                        Text(
                            if (update is UpdateState.Checking) t("正在检查更新…") else t("检查更新"),
                            maxLines = 1,
                        )
                    }
                    AppButton(
                        onClick = { Haptics.tick(context); openUrl(context, UpdateChecker.PROJECT_URL) },
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    ) {
                        Text(t("项目地址"), maxLines = 1)
                    }
                }
                when (update) {
                    is UpdateState.Available -> {
                        Text(
                            t("发现新版本") + " " + update.release.version,
                            style = MiuixTheme.textStyles.body2,
                            color = scheme.primary,
                        )
                        Row {
                            AppTextButton(
                                text = t("查看更新日志"),
                                onClick = { Haptics.tick(context); showReleaseNotes = true },
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                modifier = Modifier.weight(1f),
                            )
                            AppTextButton(
                                text = t("在浏览器打开"),
                                onClick = { Haptics.tick(context); openUrl(context, update.release.url) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    else -> Unit
                }
            }
            Spacer(Modifier.height(24.dp))

            AppButton(
                onClick = { Haptics.tick(context); confirmLogout = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(t("退出登录"), color = scheme.primary) }
        }
    }
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun openBatterySettings(context: Context) {
    runCatching {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun openExactAlarmSettings(context: Context) {
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private fun openAppDetails(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun openNotificationSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { openAppDetails(context) }
}
