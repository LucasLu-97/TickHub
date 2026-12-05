package com.luxxcas.tickhub.util

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * App-level localization. Keys are the original Chinese strings (readable in code);
 * values map to English. Language is independent of the system locale and stored
 * in DataStore. Non-UI code uses [tNow]/[tFormat]; Compose UI uses the top-level
 * [t] in L10nCompose.kt so it recomposes on language switch.
 * This file has NO Compose dependency so network/data layers can use it.
 */
object L10n {
    enum class Lang(val code: String) { ZH("zh"), EN("en") }

    private val Context.l10nDataStore by preferencesDataStore(name = "tickhub_l10n")
    private val langKey = stringPreferencesKey("language")

    private val _lang = MutableStateFlow(Lang.ZH)
    val lang: StateFlow<Lang> = _lang

    suspend fun load(context: Context) {
        val code = try { context.l10nDataStore.data.first()[langKey] } catch (e: Exception) { null }
        _lang.value = if (code == "en") Lang.EN else Lang.ZH
    }

    suspend fun set(context: Context, lang: Lang) {
        _lang.value = lang
        context.l10nDataStore.edit { it[langKey] = lang.code }
    }

    /** Current-language lookup (synchronous, for non-Compose code). */
    fun tNow(key: String): String = if (_lang.value == Lang.EN) en[key] ?: key else key

    /** Explicit English lookup (used by Compose recomposition). */
    fun tEn(key: String): String = en[key] ?: key

    /** Translate a key and substitute {0}, {1}... placeholders (synchronous).
     *  Single pass over the template so a parameter containing "{1}" cannot be
     *  re-substituted by later iterations. */
    fun tFormat(key: String, args: List<String>): String =
        if (_lang.value == Lang.EN) tFormatEn(key, args) else formatZh(key, args)

    /** Chinese source template (keys are the Chinese strings themselves). */
    fun formatZh(key: String, args: List<String>): String = substitute(key, args)

    /** Explicit English formatting for Compose recomposition. */
    fun tFormatEn(key: String, args: List<String>): String = substitute(en[key] ?: key, args)

    private fun substitute(template: String, args: List<String>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < template.length) {
            if (template[i] == '{') {
                val end = template.indexOf('}', i + 1)
                if (end > i) {
                    val idx = template.substring(i + 1, end).toIntOrNull()
                    if (idx != null && idx in args.indices) {
                        sb.append(args[idx]); i = end + 1; continue
                    }
                }
            }
            sb.append(template[i]); i++
        }
        return sb.toString()
    }

    private val en = mapOf(
        // ---- common ----
        "取消" to "Cancel", "确定" to "OK", "删除" to "Delete", "全选" to "Select all",
        "保存" to "Save", "重试" to "Retry", "修改" to "Edit", "移除" to "Remove",
        "启用" to "Enable", "立即触发" to "Trigger", "编辑" to "Edit",
        "成功" to "Success", "失败" to "Failed", "跳过" to "Skipped", "补触发" to "Catch-up",
        "执行中" to "Running", "工作流" to "Workflow", "设置" to "Settings", "仓库" to "Repos",
        "规则" to "Rules", "历史" to "History", "未登录" to "Not signed in",
        "仓库纳管" to "Managed repos",
        "重新获取设备码" to "New code", "确认触发" to "Trigger",
        "确认立即触发" to "Trigger", "未分类" to "Uncategorized",
        "私有" to "Private", "公开" to "Public", "头像" to "Avatar",
        // ---- login ----
        "用 GitHub 登录" to "Sign in with GitHub",
        "用 GitHub 登录，把手机变成 Actions 调度中心" to "Sign in to schedule Actions",
        "GitHub Client ID 未注入，请联系开发者。" to "Client ID missing. Contact developer.",
        "正在请求设备码…" to "Requesting device code…",
        "在浏览器输入此设备码" to "Enter this code in browser",
        "设备码已复制" to "Device code copied",
        "复制设备码" to "Copy code",
        "打开 GitHub 授权页面" to "Open GitHub",
        "授权页面显示「GitHub CLI」属正常现象——TickHub 使用 GitHub 官方公开登录方式，请放心授权。" to "Seeing \"GitHub CLI\" is normal. Safe to authorize.",
        "请在浏览器输入设备码完成授权，完成后本 APP 会自动进入，无需其他操作" to "Enter code in browser; app continues automatically.",
        "正在等待授权完成，登录会自动继续，请稍候…" to "Waiting for authorization…",
        "正在确认授权结果，请稍候…" to "Confirming…",
        "GitHub 用户" to "GitHub user",
        "登录成功：" to "Signed in as: ",
        "设备码已过期，请重新发起" to "Device code expired, please retry",
        "你拒绝了授权" to "You denied the authorization",
        "授权超时，请重试" to "Authorization timed out",
        "GitHub Client ID 未配置，请先在 OAuth App 注册后重新构建" to "GitHub Client ID not configured. Register an OAuth App and rebuild.",
        "GitHub 未启用设备码登录，请检查 OAuth App 配置" to "Device flow is disabled on GitHub. Check your OAuth App settings.",
        "GitHub Client ID 未配置或无效，请检查 OAuth App 配置" to "GitHub Client ID is missing or invalid. Check your OAuth App settings.",
        "GitHub 授权配置错误，请检查 Client ID 与 Secret" to "GitHub authorization is misconfigured. Check your Client ID and secret.",
        "授权失败，请重试" to "Authorization failed. Please retry.",
        "无法确认账号，请重试" to "Could not verify your account. Please retry.",
        "请求设备码失败：网络不可达" to "Failed to request device code: network unreachable",
        "响应缺少 access_token" to "Response missing access_token",
        // ---- repos ----
        "扫描仓库与工作流" to "Scan repos",
        "已纳管 " to "Managing ",
        " 个工作流 / " to " workflows / ",
        " 个仓库（下拉可刷新头像与纳管项）" to " repos (pull down to refresh)",
        "登录成功：{0}" to "Signed in as {0}",
        // AuthViewModel 的降级提示单独使用此 key（不走上面的整句模板）
        "安全存储不可用，重启后需重新登录" to "Secure storage unavailable — sign in again after restart",
        "扫描完成" to "Scan complete",
        "调试日志" to "Debug log",
        "开关即入口：点此查看/导出日志；默认关闭以省电" to "Switch and entry in one: tap here to view/export logs; off by default to save power",
        "{0} 等 {1} 个工作流" to "{0} and {1} workflows",
        "扫描完成，{0} 个仓库的工作流读取失败" to "Scan complete, failed to read workflows of {0} repo(s)",
        "扫描完成，已删除 {0} 条关联规则" to "Scan complete, removed {0} linked rule(s)",
        "扫描完成，删除 {0} 条关联规则，{1} 个仓库读取失败" to "Scan complete, removed {0} linked rule(s), {1} repo(s) failed to read",
        "GitHub 访问频率受限，请稍后再试" to "GitHub rate limit reached, please retry later",
        "GitHub 访问被拒绝，请检查 Token 或仓库权限" to "GitHub access denied. Check your token or repository permissions.",
        "通知权限" to "Notification permission",
        "未允许通知，执行结果、授权过期和节假日刷新提醒都不会显示。" to "Notifications are off. Results, expired login and holiday refresh notices will not be shown.",
        "去开启通知权限" to "Enable notifications",
        "打开调试日志" to "Open debug log",
        "GitHub 服务暂时不可用，请稍后再试" to "GitHub service unavailable, please retry later",
        "正在扫描仓库与工作流…" to "Scanning…",
        "将立即触发工作流「" to "This will trigger workflow \"",
        "」，确定继续？" to "\". Continue?",
        // ---- rules ----
        "触发规则" to "Trigger rules",
        "请先在「仓库」页勾选要纳管的工作流，再来创建规则。" to "Select workflows on Repos tab first.",
        "还没有规则，点击右上角 ＋ 新建规则。" to "No rules yet. Tap + to create one.",
        "单次" to "Once", "每天" to "Daily", "每周" to "Weekly",
        "法定工作日" to "Weekdays", "法定节假日" to "Holidays",
        "每隔X天" to "Every N days", "下次：" to "Next: ",
        "工作流 #" to "Workflow #",
        "新建触发规则" to "New trigger rule", "编辑触发规则" to "Edit trigger rule",
        "① 选择仓库（点开后勾选工作流，可多选）" to "1. Select repo & workflows",
        "还没有纳管的工作流。请先在「仓库」页勾选工作流。" to "No workflows selected yet.",
        "② 触发时间（可添加多个时段）" to "2. Trigger times",
        "时间" to "Time ", "＋ 添加时间段" to "+ Add time slot",
        "③ 重复周期" to "3. Repeat",
        "选择星期（可多选）" to "Select days",
        "④ 随机漂移（规避签到规律检测）" to "4. Random delay",
        "不漂移" to "No jitter", "分" to " min",
        "请至少勾选一个工作流" to "Select a workflow",
        "请至少选择一个星期" to "Select a day",
        "日期：" to "Date: ", "每隔 " to "Every ", " 天" to " days", " 天（1=每天）" to " days (1 = daily)",
        "起始日期：" to "Start date: ", "间隔天数" to "Interval (days)",
        "选择时间" to "Select time", "选择日期" to "Select date",
        "一" to "Mon", "二" to "Tue", "三" to "Wed", "四" to "Thu", "五" to "Fri", "六" to "Sat", "日" to "Sun",
        // ---- history ----
        "触发历史" to "Trigger history",
        "最近 " to "Last ",
        " 条记录" to " records",
        "还没有触发记录。创建规则并到点后，记录会显示在这里。" to "No records yet.",
        "计划：" to "Planned: ", "实际：" to "Fired: ", "耗时 " to "Duration: ",
        // ---- settings ----
        "后台运行" to "Background running",
        "⚠ 电池优化开启，定时可能延迟" to "Battery optimization on - alarms may be delayed",
        "✓ 已加入电池白名单" to "Battery whitelist enabled",
        "国产 ROM 请开启「自启动」，否则划掉后台后不会执行。" to "On Chinese ROMs, enable Auto-start or scheduled tasks stop when swiped away.",
        "电池无限制" to "Battery",
        "自启动设置" to "Auto-start",
        "精确闹钟" to "Exact alarms",
        "✓ 已允许精确闹钟，触发更准时" to "Exact alarms allowed for accurate triggers",
        "⚠ 未允许精确闹钟，触发可能延迟数分钟" to "Exact alarms off - triggers may be delayed",
        "去开启精确闹钟" to "Enable alarms",
        "TickHub · 精确闹钟未开启" to "TickHub · Exact alarms off",
        "请在设置开启精确闹钟，否则定时可能延迟数分钟" to "Enable exact alarms in Settings; triggers may be delayed otherwise",
        "执行状态监测" to "Execution status",
        "触发时显示进度与用时，仅前台刷新" to "Show live progress and elapsed time while the app is open",
        "执行结果通知" to "Result notifications",
        "任务完成后通知成功或失败，并显示真实用时" to "Notify success or failure with the real run duration when a task finishes",
        "触感反馈" to "Haptics",
        "开关、滑动、拨轮、页面切换的短震动反馈" to "Short vibration on toggles, swipes, wheel pickers and tab changes",
        "网络恢复机制" to "Network recovery",
        "到点唤醒手机，无网络时最多等待 3 分钟，联网后立即触发，避免夜间断网漏签。" to "Wakes the phone at the set time; waits up to 3 min offline, then fires as soon as the network returns.",
        "退出登录" to "Sign out",
        "语言" to "Language",
        "中文" to "Chinese",
        "English" to "English",
        // ---- log screen ----
        "记录闹钟注册/触发、网络等待、dispatch 全过程，可导出分析故障" to "Export logs for diagnosis",
        "刷新" to "Refresh", "日志已复制，可粘贴发送" to "Log copied",
        "复制全部" to "Copy all", "分享日志文件" to "Share log file", "已清空" to "Cleared",
        "清空" to "Clear", "暂无日志文件" to "No log file yet", "TickHub 调试日志" to "TickHub debug log",
        "分享日志" to "Share log", "日志未初始化" to "Log not initialized", "（暂无日志）" to "(no logs yet)",
        "触发结果通知" to "Trigger result",
        "工作流触发执行完成后的普通结果通知" to "Normal result notification after a workflow run finishes",
        // ---- notifications / errors ----
        "执行成功" to "Run succeeded", "执行失败" to "Run failed",
        "TickHub · 执行结果未确认" to "TickHub · Result unconfirmed",
        "无法从 GitHub 获取执行结果，请到仓库页查看" to "Result unavailable; check Repos tab",
        " 用时 " to " · ", "未登录，token 缺失" to "Not signed in, token missing",
        "分享失败：" to "Share failed: ",
        "等待网络超时（{0}分钟）" to "Network wait timed out ({0} min)",
        "仓库名无效：{0}" to "Invalid repo: {0}",
        "工作流 {0} 触发失败：{1}" to "Workflow {0} failed: {1}",
        "执行异常：{0}" to "Execution error: {0}",
        "规则未选择任何工作流" to "No workflow selected for this rule",
        "手动触发失败：{0}" to "Manual trigger failed: {0}",
        "读取日志失败：{0}" to "Failed to read log: {0}",
        "已删除 {0} 条关联规则" to "Removed {0} linked rule(s)",
        "纳管" to "Managed",
        "开" to "On",
        "关" to "Off",
        "切换主题" to "Switch theme",
        "新建规则" to "New rule",
        "返回" to "Back",
        "TickHub · 节假日数据已更新" to "TickHub · Holiday data updated",
        "TickHub · 节假日数据拉取失败" to "TickHub · Holiday data fetch failed",
        "TickHub · 节假日数据已是最新" to "TickHub · Holiday data already current",
        "无需重新下载，现有放假安排可正常使用" to "No download needed; current schedule is ready to use",
        "手动刷新，已成功获取{0}法定日期信息" to "Manual refresh: fetched statutory dates for {0}",
        "年度自动刷新成功，已获取次年放假安排" to "Annual refresh OK; next year's schedule fetched",
        "请检查网络后重试；可到设置关闭再开启节假日开关重新拉取" to "Check your connection and retry; toggle the holiday switch off/on in Settings to refetch",
        "TickHub · 登录已失效" to "TickHub · Sign-in expired",
        "请重新登录以恢复定时触发" to "Please sign in again to restore scheduling",
        "登录失效，结果未确认，请重新登录后查看" to "Sign-in expired; result unconfirmed. Sign in again to view it.",
        "一次性规则的日期或时间已过，请选择未来的时间" to "One-time date/time has passed; choose a future time",
        "、" to ", ", "年" to "",
        "中国法定节假日" to "China holidays",
        "仅中国用户需要：开启后拉取节假日数据，支持「法定工作日/节假日」周期。非中国地区不支持此周期。" to "For China only: downloads holiday data to enable workday/holiday schedules. Not supported in other regions.",
        "关闭会停用法定节假日规则" to "Turning this off disables statutory holiday rules",
        "浅色" to "Light", "深色" to "Dark", "跟随系统" to "System",
        "仓库 " to "Repo ", " 工作流" to " workflows", "将立即触发「" to "This will trigger \"",
        "法定工作日/节假日仅中国用户可用：请先在设置开启「中国法定节假日」。非中国地区不支持此周期。" to "Workday/holiday schedules are China-only. Enable China holidays in Settings first. Not available in other regions.",
        "节假日数据未就绪，请在设置开启「中国法定节假日」" to "Holiday data unavailable — enable China holidays in Settings",
        "网络错误：{0}" to "Network error: {0}", "解析响应失败：{0}" to "Failed to parse response: {0}",
        "工作流执行失败（GitHub 结论）" to "Workflow run failed (GitHub conclusion)",
        // ---- 1.0.2 additions ----
        "日志可能包含用户名和私有仓库名，分享前请检查" to "Logs may contain usernames and private repository names. Check before sharing.",
        "退出登录会清除本地规则、触发历史与调试日志，且不可恢复。确定继续？" to "Signing out clears local rules, trigger history and debug logs. This cannot be undone. Continue?",
        "确认退出" to "Sign out",
        "所选工作流不可用，请返回仓库页重新勾选" to "Selected workflows are unavailable. Please reselect on the Repos tab.",
        "工作流集合已变更，重试状态已清除" to "Workflow set changed; retry state cleared",
        "未找到浏览器，请手动访问 github.com/login/device" to "No browser found. Please visit github.com/login/device manually.",
        "授权地址：" to "Authorization URL: ",
        "重要提醒" to "Important alerts",
        "登录失效或执行失败等重要提醒" to "Important alerts such as sign-in expiry or failed runs",
        // ---- About / updates ----
        "关于" to "About",
        "当前版本" to "Current version",
        "检查更新" to "Check for updates",
        "正在检查更新…" to "Checking for updates…",
        "已是最新版本" to "You are up to date",
        "检查更新失败，请稍后重试" to "Update check failed. Please try again later.",
        "检查更新失败" to "Update check failed",
        "发现新版本" to "New version available",
        "查看更新日志" to "View release notes",
        "项目地址" to "Project home",
        "在浏览器打开" to "Open in browser",
        "切换主题" to "Switch theme",
    )
}
