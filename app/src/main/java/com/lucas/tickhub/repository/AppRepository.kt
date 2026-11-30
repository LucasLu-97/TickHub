package com.lucas.tickhub.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lucas.tickhub.data.HolidayYearData
import com.lucas.tickhub.data.RepoItem
import com.lucas.tickhub.data.Rule
import com.lucas.tickhub.data.RuleStatus
import com.lucas.tickhub.data.RuleType
import com.lucas.tickhub.data.ScanSnapshot
import com.lucas.tickhub.data.TriggerLog
import com.lucas.tickhub.data.WorkflowItem
import com.lucas.tickhub.domain.RuleEngine
import com.lucas.tickhub.network.ApiResult
import com.lucas.tickhub.network.GitHubApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "tickhub_data")

/** Cold-start preference snapshot read in a single DataStore transaction. */
data class InitialPrefs(
    val orders: Map<String, List<String>> = emptyMap(),
    val showExecution: Boolean = true,
    val runTracking: Boolean = true,
    val haptics: Boolean = true,
    val holiday: Boolean = false,
    val themeMode: Int = 2,
    val debugLog: Boolean = false
)

/**
 * Repository for scanned repos/workflows and selection state.
 * Uses DataStore + JSON instead of Room to avoid the KSP/Kotlin version conflict
 * documented in the requirements (see §6.2 / risk R5).
 */
class AppRepository(private val context: Context, private val api: GitHubApi) {

    init {
        // 让 HolidayCalendar.loadYears(year) 这类无参 Context 入口可用。
        HolidayCalendar.init(context)
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val snapshotKey = stringPreferencesKey("scan_snapshot_json")
    private val rulesKey = stringPreferencesKey("rules_json")
    private val logsKey = stringPreferencesKey("trigger_logs_json")
    // Corrupt payloads are preserved before the key is reset, so a later write
    // never silently destroys recoverable user data.
    private val snapshotBackupKey = stringPreferencesKey("scan_snapshot_json_corrupt_backup")
    private val rulesBackupKey = stringPreferencesKey("rules_json_corrupt_backup")
    private val logsBackupKey = stringPreferencesKey("trigger_logs_json_corrupt_backup")
    private val tokenUserKey = stringPreferencesKey("logged_in_user")
    private val avatarKey = stringPreferencesKey("avatar_url")
    private val lastScanKey = longPreferencesKey("last_scan_at")
    private val runningKey = stringPreferencesKey("running_executions_json") // ruleId -> startTime
    private val showExecutionKey = androidx.datastore.preferences.core.booleanPreferencesKey("show_execution_status")
    private val runTrackingKey = androidx.datastore.preferences.core.booleanPreferencesKey("run_tracking_enabled")
    private val hapticsKey = androidx.datastore.preferences.core.booleanPreferencesKey("haptics_enabled")
    private val themeModeKey = androidx.datastore.preferences.core.intPreferencesKey("theme_mode")
    private val debugLogKey = androidx.datastore.preferences.core.booleanPreferencesKey("debug_log_enabled")

    /**
     * 公开 Flow 的 JSON 损坏也走 preserveCorrupt：先在事务里备份原始字符串，
     * 再降级为空值。日志不打印异常 message（可能夹带原始 JSON/用户名）。
     */
    private fun <T> decodeFlow(
        key: Preferences.Key<String>,
        backupKey: Preferences.Key<String>,
        fallback: T,
        label: String,
        decoder: (String) -> T
    ): Flow<T> = flow {
        context.dataStore.data.collect { prefs ->
            val raw = prefs[key]
            if (raw.isNullOrBlank()) {
                emit(fallback)
                return@collect
            }
            try {
                emit(decoder(raw))
            } catch (e: Exception) {
                context.dataStore.edit { p -> preserveCorrupt(p, backupKey, raw) }
                com.lucas.tickhub.util.AppLogger.e("DataIntegrity", "$label JSON 损坏，已备份并降级")
                emit(fallback)
            }
        }
    }

    val snapshot: Flow<ScanSnapshot> = decodeFlow(
        snapshotKey, snapshotBackupKey, ScanSnapshot(), "snapshot"
    ) { json.decodeFromString<ScanSnapshot>(it) }

    val loggedInUser: Flow<String?> = context.dataStore.data.map { it[tokenUserKey] }

    /** 一次性读取当前登录用户名：换账号登录时用来判断旧数据是否属于另一个账号。 */
    suspend fun loggedInUserOnce(): String? = loggedInUser.first()

    val rules: Flow<List<Rule>> = decodeFlow(
        rulesKey, rulesBackupKey, emptyList(), "rules"
    ) { json.decodeFromString<List<Rule>>(it) }

    val logs: Flow<List<TriggerLog>> = decodeFlow(
        logsKey, logsBackupKey, emptyList(), "logs"
    ) { json.decodeFromString<List<TriggerLog>>(it) }

    /**
     * 调度组使用的一致性快照：rules / logs / snapshot / runTracking / runningStart
     * 全部来自同一次 DataStore 读取，避免多次 first() 之间出现状态漂移。
     */
    suspend fun readDispatchSnapshot(): DispatchSnapshot {
        val prefs = context.dataStore.data.first()
        return DispatchSnapshot(
            rules = readRules(prefs),
            logs = readLogs(prefs),
            snapshot = readSnapshot(prefs),
            runTracking = prefs[runTrackingKey] ?: true,
            // 并发在途时取最早的一条作为执行起点（用于日志时长估算）。
            runningStart = runningOnce(prefs).values.minOrNull()
        )
    }


    // fixed 3-minute cap per product decision; kept as a setting key for compatibility
    companion object {
        /** Fixed 3-minute network wait cap (was a never-written preference). */
        const val NETWORK_WAIT_MINUTES = 3
    }
    suspend fun getNetworkWaitMinutesOnce(): Int = NETWORK_WAIT_MINUTES

    suspend fun getSnapshotOnce(): com.lucas.tickhub.data.ScanSnapshot = snapshot.first()

    suspend fun getRulesOnce(): List<Rule> = rules.first()

    suspend fun getLogsOnce(): List<TriggerLog> = logs.first()

    /** Compute next fire time with holiday calendar + deterministic drift.
     *  Only the current and next year are loaded. If next-year data has not
     *  been published, that year falls back to the ordinary calendar. */
    suspend fun computeNextFire(rule: Rule, from: LocalDateTime): Pair<LocalDateTime?, Long?> {
        val year = from.year
        // 只加载当年+明年，且只走一次 DataStore/缓存读取；超窗年份用空数据兜底。
        val years = HolidayCalendar.loadYears(context, year)
        val isWorkday: (LocalDate) -> Boolean = { d ->
            HolidayCalendar.isLegalWorkday(
                years[d.year] ?: HolidayYearData(d.year, emptyList()), d
            )
        }
        val isHoliday: (LocalDate) -> Boolean = { d ->
            HolidayCalendar.isLegalHoliday(
                years[d.year] ?: HolidayYearData(d.year, emptyList()), d
            )
        }

        // 只有当年数据缺失才需要探测；明年数据未发布不等同于探测，
        // 直接按普通日历日处理，避免规则冻结 11 个月。
        val workdayDataMissing = RuleEngine.workdayNeedsProbe(
            rule.type,
            years.getValue(year).days.isNotEmpty()
        )
        if (workdayDataMissing) {
            com.lucas.tickhub.util.AppLogger.w("Repo", "workday calendar missing — keep ENABLED, probe in 30d")
            val probe = from.plusDays(30)
            val base = RuleEngine.toEpochMillis(probe)
            return probe to RuleEngine.applyDrift(rule.id, base, rule.driftMinutes)
        }

        val next = RuleEngine.computeNextFire(rule, from, isWorkday, isHoliday)

        // C4 (hardened): a holiday rule whose 400-day scan finds NO matching day
        // means the calendar data for the coming year is not available yet.
        // Returning null here would mark the rule COMPLETED FOREVER — e.g. in late
        // 2026 the 2027 data is not published until mid-December, so the rule would
        // otherwise silently die for all of 2027. Instead keep it ENABLED and probe
        // again in 30 days. This also avoids silently
        // falling back to Mon-Fri for LEGAL_WORKDAY (would check in on statutory
        // holidays and skip make-up weekends).
        if (RuleEngine.holidayRuleNeedsProbe(rule.type, next)) {
            com.lucas.tickhub.util.AppLogger.w("Repo", "holiday data missing — keep ENABLED, probe in 30d")
            val probe = from.plusDays(30)
            val base = RuleEngine.toEpochMillis(probe)
            return probe to RuleEngine.applyDrift(rule.id, base, rule.driftMinutes)
        }

        val base = next?.let { RuleEngine.toEpochMillis(it) }
        val effective = base?.let { baseMs ->
            var drifted = RuleEngine.applyDrift(rule.id, baseMs, rule.driftMinutes)
            // A drift window larger than the gap to the next base slot must not
            // swallow that slot (e.g. 08:00 drifting past 08:20). Clamp to just
            // before the next base time so both slots still fire.
            if (drifted > baseMs) {
                val following = RuleEngine.computeNextFire(
                    rule, RuleEngine.fromEpochMillis(baseMs).plusNanos(1_000_000), isWorkday, isHoliday
                )?.let { RuleEngine.toEpochMillis(it) }
                if (following != null && drifted >= following) drifted = following - 1
            }
            drifted
        }
        return next to effective
    }

    /**
     * Guard for holiday rules. With calendar data the date must match it;
     * without data (next-year notices unpublished) the ordinary calendar
     * decides: weekends off, weekdays on. Other rule types are always valid.
     */
    suspend fun isHolidaySlotValid(rule: Rule, atEpoch: Long): Boolean {
        // 非 LEGAL_* 规则没有假日语义，直接放行，避免无谓读取假日 DataStore。
        if (rule.type != RuleType.LEGAL_HOLIDAY && rule.type != RuleType.LEGAL_WORKDAY) return true
        val date = java.time.Instant.ofEpochMilli(atEpoch)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val data = HolidayCalendar.load(context, date.year)
        val ordinaryMatches = if (rule.type == RuleType.LEGAL_HOLIDAY) {
            date.dayOfWeek.value > 5
        } else {
            date.dayOfWeek.value <= 5
        }
        val matches = if (rule.type == RuleType.LEGAL_HOLIDAY) {
            HolidayCalendar.isLegalHoliday(data, date)
        } else {
            HolidayCalendar.isLegalWorkday(data, date)
        }
        return RuleEngine.holidaySlotValid(
            rule.type, data.days.isNotEmpty(), matches, ordinaryMatches
        )
    }

    suspend fun getRuleOnce(id: String): Rule? = getRulesOnce().firstOrNull { it.id == id }

    /** Atomically update a rule from the LATEST stored object via a patch lambda.
     *  Prevents stale-object overwrites when multiple workers/VMs touch one rule.
     *  Returns the updated rule (or null if the rule no longer exists). */
    suspend fun updateRuleFields(id: String, patch: (Rule) -> Rule): Rule? {
        var result: Rule? = null
        context.dataStore.edit { prefs ->
            val current = readRules(prefs).toMutableList()
            val idx = current.indexOfFirst { it.id == id }
            if (idx >= 0) {
                val updated = patch(current[idx]) // patch the LATEST object, not a stale snapshot
                current[idx] = updated
                result = updated
                prefs[rulesKey] = json.encodeToString(current)
            }
        }
        return result
    }

    /**
     * CRITICAL atomicity: write the outcome log and apply the rule transition in
     * ONE dataStore.edit. A process kill between the two can no longer leave a
     * SUCCESS log with an un-advanced rule (slot stranded forever) or vice versa.
     * Returns the updated rule so the caller can re-register the alarm.
     */
    suspend fun commitDispatchOutcome(
        log: TriggerLog,
        tracking: Boolean,
        ruleId: String,
        transition: DispatchTransition
    ): Rule? {
        var result: Rule? = null
        context.dataStore.edit { prefs ->
            // 1) append log (newest first, 200-cap with 24h tracking expiry)
            val logs = readLogs(prefs).toMutableList()
            logs.add(0, if (tracking) log.copy(tracking = true) else log)
            prefs[logsKey] = json.encodeToString(RepositoryPure.trimLogs(logs, System.currentTimeMillis()))

            // 2) patch rule from the LATEST stored object
            val rules = readRules(prefs).toMutableList()
            val idx = rules.indexOfFirst { it.id == ruleId }
            if (idx >= 0) {
                val cur = rules[idx]
                // Pure state machine — see TransitionApplier (JVM-testable).
                val updated = TransitionApplier.apply(cur, transition, System.currentTimeMillis())
                rules[idx] = updated
                result = updated
                prefs[rulesKey] = json.encodeToString(rules)
            }
        }
        return result
    }

    /** Drop workflow ids that were really deleted remotely. Rules left with no
     *  workflow are removed; surviving rules are trimmed so a partial deletion
     *  no longer produces a permanent 404 on every trigger. */
    private fun pruneRulesToSurvivingWorkflows(prefs: Preferences, survivingIds: Set<Long>): List<Rule> =
        readRules(prefs).mapNotNull { rule ->
            val allIds = rule.resolvedWorkflowIds()
            val keptIds = allIds.filter { it in survivingIds }
            if (keptIds.isEmpty()) return@mapNotNull null
            // 名字必须按 id 在原始列表中的位置取；用 keptIds 的下标会在删掉前面的
            // workflow 后把后面的名字错配到保留项上。
            val keptNames = keptIds.map { id ->
                rule.workflowNames.getOrNull(allIds.indexOf(id)) ?: rule.workflowName
            }
            rule.copy(
                workflowId = 0L, // legacy single-id field no longer trusted
                workflowIds = keptIds,
                workflowName = keptNames.firstOrNull().orEmpty(),
                workflowNames = keptNames
            )
        }

    /** 仓库改名同步：纯逻辑在 RepositoryPure（JVM 可测），这里只做脱敏日志。
     *  私有仓库全名属于敏感信息，不写进磁盘日志；仅记录 repoId。 */
    private fun syncRuleRepoNames(rules: List<Rule>, repos: List<RepoItem>): List<Rule> {
        val updated = RepositoryPure.syncRuleRepoNames(rules, repos)
        rules.zip(updated).forEach { (old, new) ->
            if (old.repoFullName != new.repoFullName) {
                com.lucas.tickhub.util.AppLogger.i("Repo", "rule repo ${old.repoId} full name updated")
            }
        }
        return updated
    }

    /** Add a log. [tracking] is set atomically at insert time so a crash between
     *  addLog and the tracker Worker keep a log tracked from the very first poll. */
    suspend fun addLog(log: TriggerLog, tracking: Boolean = false) {
        context.dataStore.edit { prefs ->
            val current = readLogs(prefs).toMutableList()
            current.add(0, if (tracking) log.copy(tracking = true) else log) // newest first
            prefs[logsKey] = json.encodeToString(RepositoryPure.trimLogs(current, System.currentTimeMillis()))
        }
    }

    /** Attach discovered GitHub run ids to a log and mark it as tracking. */
    suspend fun updateLogTracking(logId: String, runIds: Map<String, Long>) {
        context.dataStore.edit { prefs ->
            val logs = readLogs(prefs).toMutableList()
            val idx = logs.indexOfFirst { it.id == logId }
            if (idx >= 0) {
                logs[idx] = logs[idx].copy(runIds = runIds, tracking = runIds.isNotEmpty())
                prefs[logsKey] = json.encodeToString(RepositoryPure.trimLogs(logs, System.currentTimeMillis()))
            }
        }
    }

    /** Update the live-growing duration of a still-tracking log (keeps tracking=true). */
    suspend fun updateLogElapsed(logId: String, durationMs: Long) {
        context.dataStore.edit { prefs ->
            val logs = readLogs(prefs).toMutableList()
            val idx = logs.indexOfFirst { it.id == logId }
            if (idx >= 0) {
                logs[idx] = logs[idx].copy(durationMs = durationMs, tracking = true)
                prefs[logsKey] = json.encodeToString(RepositoryPure.trimLogs(logs, System.currentTimeMillis()))
            }
        }
    }

    /** Stop tracking after the safety net without flipping a successful dispatch to FAILED. */
    suspend fun finalizeUnconfirmed(logId: String, durationMs: Long) {
        context.dataStore.edit { prefs ->
            val logs = readLogs(prefs).toMutableList()
            val idx = logs.indexOfFirst { it.id == logId }
            if (idx >= 0) {
                logs[idx] = logs[idx].copy(durationMs = durationMs, tracking = false)
                prefs[logsKey] = json.encodeToString(RepositoryPure.trimLogs(logs, System.currentTimeMillis()))
            }
        }
    }

    /** Finalize a tracked log with the real GitHub run duration and conclusion. */
    suspend fun finalizeLog(logId: String, durationMs: Long, success: Boolean, cancelled: Boolean = false) {
        context.dataStore.edit { prefs ->
            val logs = readLogs(prefs).toMutableList()
            val idx = logs.indexOfFirst { it.id == logId }
            if (idx >= 0) {
                val old = logs[idx]
                val newStatus = if (cancelled) com.lucas.tickhub.data.TriggerStatus.SKIPPED
                else if (success) {
                    if (old.isMakeup) com.lucas.tickhub.data.TriggerStatus.MAKEUP
                    else com.lucas.tickhub.data.TriggerStatus.SUCCESS
                } else com.lucas.tickhub.data.TriggerStatus.FAILED
                logs[idx] = old.copy(
                    status = newStatus,
                    httpCode = null,
                    errorMessage = if (success || cancelled) null else "工作流执行失败（GitHub 结论）",
                    errorKey = if (success || cancelled) null else "工作流执行失败（GitHub 结论）",
                    errorArgs = emptyList(),
                    durationMs = durationMs,
                    tracking = false
                )
                prefs[logsKey] = json.encodeToString(RepositoryPure.trimLogs(logs, System.currentTimeMillis()))
            }
        }
    }

    suspend fun deleteLog(id: String) {
        context.dataStore.edit { prefs ->
            val kept = readLogs(prefs).filterNot { it.id == id }
            prefs[logsKey] = json.encodeToString(kept)
        }
    }

    // ---- execution status (running tasks) ----
    // Includes BOTH the short-lived dispatch Worker window AND logs still being
    // tracked against GitHub. So the spinner keeps running for the whole real
    // execution (minutes), not just the few seconds of the HTTP dispatch.
    // 30s ticker：DataStore 没有写入时也要重算一次，让进程死亡留下的陈旧项
    // 自己从 UI 消失；磁盘上的收敛由 runningOnce 在下次写入时过滤完成。
    private val thirtySecondTicker: Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(30_000L)
        }
    }

    private fun buildRunningExecutions(prefs: Preferences): Map<String, Long> {
        // 超过 30 分钟的旧条目视为陈旧，不再让 UI 永久转圈。
        val result = runningOnce(prefs).toMutableMap()

        // merge in every log whose GitHub run is still executing
        readLogs(prefs).filter { it.tracking }.forEach { log ->
            // Manual triggers all share MANUAL_RULE_ID; key them by log id so
            // concurrent manual runs do not overwrite each other's start time.
            val key = if (log.isManual) log.id else log.ruleId
            val existing = result[key]
            val start = log.firedAt ?: 0L
            if (existing == null || start < existing) result[key] = start
        }
        return result
    }

    val runningExecutions: Flow<Map<String, Long>> =
        context.dataStore.data.combine(thirtySecondTicker) { prefs, _ -> buildRunningExecutions(prefs) }

    val showExecutionStatus: Flow<Boolean> = context.dataStore.data.map { it[showExecutionKey] ?: true }


    /** Theme mode: 0=light, 1=dark, 2=system. Defaults to system (2). */
    val themeMode: Flow<Int> = context.dataStore.data.map { it[themeModeKey] ?: 2 }

    /** Atomic read-modify-write inside a single edit — rapid double-taps can't
     *  both read the same old value and collapse two cycles into one. */
    suspend fun cycleThemeMode() {
        context.dataStore.edit { prefs ->
            val cur = prefs[themeModeKey] ?: 2
            prefs[themeModeKey] = (cur + 1) % 3
        }
    }

    suspend fun setShowExecutionStatus(enabled: Boolean) {
        context.dataStore.edit { it[showExecutionKey] = enabled }
    }

    val runTrackingEnabled: Flow<Boolean> = context.dataStore.data.map { it[runTrackingKey] ?: true }

    suspend fun setRunTrackingEnabled(enabled: Boolean) {
        context.dataStore.edit { it[runTrackingKey] = enabled }
    }

    suspend fun isRunTrackingEnabledOnce(): Boolean = context.dataStore.data.first()[runTrackingKey] ?: true
    /** Debug log opt-in — off by default to avoid routine disk IO. */
    val debugLogEnabled: Flow<Boolean> = context.dataStore.data.map { it[debugLogKey] ?: false }
    suspend fun setDebugLogEnabled(enabled: Boolean) {
        context.dataStore.edit { it[debugLogKey] = enabled }
    }


    val hapticsEnabled: Flow<Boolean> = context.dataStore.data.map { it[hapticsKey] ?: true }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[hapticsKey] = enabled }
    }

    // ---- Chinese statutory holiday calendar (China-only, opt-in, default off) ----
    private val holidayEnabledKey = androidx.datastore.preferences.core.booleanPreferencesKey("holiday_calendar_enabled")

    val holidayEnabled: Flow<Boolean> = context.dataStore.data.map { it[holidayEnabledKey] ?: false }
    suspend fun holidayEnabledOnce(): Boolean = runCatching { context.dataStore.data.first()[holidayEnabledKey] ?: false }.getOrDefault(false)
    suspend fun setHolidayEnabled(enabled: Boolean) {
        context.dataStore.edit { it[holidayEnabledKey] = enabled }
    }

    private val timezoneKey = androidx.datastore.preferences.core.stringPreferencesKey("app_timezone_id")
    suspend fun getSavedTimezone(): String? = context.dataStore.data.first()[timezoneKey]
    suspend fun setSavedTimezone(tz: String) { context.dataStore.edit { it[timezoneKey] = tz } }

    private val holidayAnnualFetchYearKey = androidx.datastore.preferences.core.intPreferencesKey("holiday_annual_fetch_year")
    suspend fun holidayAnnualFetchYearOnce(): Int = context.dataStore.data.first()[holidayAnnualFetchYearKey] ?: 0

    // One-shot flag for the January catch-up pull (avoid retrying every launch).
    private val holidayJanFallbackYearKey = androidx.datastore.preferences.core.intPreferencesKey("holiday_jan_fallback_year")
    suspend fun holidayJanFallbackDoneOnce(): Boolean =
        context.dataStore.data.first()[holidayJanFallbackYearKey] == java.time.LocalDate.now().year
    suspend fun markHolidayJanFallbackDone() = setHolidayJanFallbackDone(true)

    /** SettingsState 需要 Boolean 入口；false 表示清除当年的“已尝试”标记。 */
    suspend fun setHolidayJanFallbackDone(done: Boolean) {
        context.dataStore.edit { p ->
            if (done) p[holidayJanFallbackYearKey] = java.time.LocalDate.now().year
            else p.remove(holidayJanFallbackYearKey)
        }
    }

    suspend fun setHolidayAnnualFetchYear(year: Int) {
        context.dataStore.edit { it[holidayAnnualFetchYearKey] = year }
    }

    // ---- card ordering (reorder by long-press drag) ----
    private fun orderKey(kind: String) = androidx.datastore.preferences.core.stringPreferencesKey("order_$kind")

    /** Card orders as a single Flow (single source of truth for UI state). */
    val orders: Flow<Map<String, List<String>>> = context.dataStore.data.map { p ->
        listOf("repos", "rules", "logs").associateWith { kind ->
            val raw = p[orderKey(kind)] ?: return@associateWith emptyList()
            try { json.decodeFromString(raw) } catch (e: Exception) { emptyList() }
        }
    }

    suspend fun saveOrder(kind: String, ids: List<String>) {
        context.dataStore.edit { it[orderKey(kind)] = json.encodeToString(ids) }
    }

    suspend fun readOrder(kind: String): List<String> {
        val raw = context.dataStore.data.first()[orderKey(kind)] ?: return emptyList()
        return try { json.decodeFromString(raw) } catch (e: Exception) { emptyList() }
    }

    /** Cold-start optimisation: ONE DataStore read instead of eight separate
     *  `first()` calls. Same values, far less main-thread IO at startup. */
    suspend fun readInitialPrefsOnce(): InitialPrefs = runCatching {
        context.dataStore.data.first().let { p ->
            fun decodeOrder(kind: String): List<String> {
                val raw = p[orderKey(kind)] ?: return emptyList()
                return try { json.decodeFromString(raw) } catch (e: Exception) { emptyList() }
            }
            InitialPrefs(
                orders = listOf("repos", "rules", "logs").associateWith { decodeOrder(it) },
                showExecution = p[showExecutionKey] ?: true,
                runTracking = p[runTrackingKey] ?: true,
                haptics = p[hapticsKey] ?: true,
                holiday = p[holidayEnabledKey] ?: false,
                themeMode = p[themeModeKey] ?: 2,
                debugLog = p[debugLogKey] ?: false
            )
        }
    }.getOrDefault(InitialPrefs())

    /** Apply a saved id order to a list, keeping any new items at the end.
     *  纯逻辑已下沉到 RepositoryPure，保留薄转发供现有 ViewModel 调用。 */
    fun <T> applyOrder(list: List<T>, order: List<String>, idOf: (T) -> String): List<T> =
        RepositoryPure.applyOrder(list, order, idOf)

    suspend fun markRunning(ruleId: String, startAt: Long) {
        context.dataStore.edit { prefs ->
            val current = runningOnce(prefs).toMutableMap()
            current[ruleId] = startAt
            prefs[runningKey] = json.encodeToString(current)
        }
    }

    suspend fun markDone(ruleId: String) {
        context.dataStore.edit { prefs ->
            val current = runningOnce(prefs).toMutableMap()
            current.remove(ruleId)
            prefs[runningKey] = json.encodeToString(current)
        }
    }

    suspend fun runningStartOnce(ruleId: String): Long? =
        context.dataStore.data.first()[runningKey]?.let { raw ->
            try { json.decodeFromString<Map<String, Long>>(raw)[ruleId] } catch (e: Exception) { null }
        }

    private fun runningOnce(prefs: Preferences): Map<String, Long> {
        val raw = prefs[runningKey] ?: return emptyMap()
        // 过滤陈旧项：下次 markRunning/markDone 写盘时磁盘内容自然收敛。
        val staleBefore = System.currentTimeMillis() - 30 * 60_000L
        return try {
            json.decodeFromString<Map<String, Long>>(raw).filterValues { it >= staleBefore }
        } catch (e: Exception) { emptyMap() }
    }

    suspend fun saveUser(login: String, avatarUrl: String? = null) {
        context.dataStore.edit { p ->
            p[tokenUserKey] = login
            if (avatarUrl != null) p[avatarKey] = avatarUrl
        }
    }

    /** Seed a placeholder display name only when none exists — never overwrite
     *  a real name with the placeholder when /user transiently fails at login. */
    suspend fun saveUserIfMissing(login: String) {
        context.dataStore.edit { p ->
            if (p[tokenUserKey].isNullOrBlank()) p[tokenUserKey] = login
        }
    }

    val avatarUrl: Flow<String?> = context.dataStore.data.map { it[avatarKey] }

    /** Remove every account-scoped datum on logout. Preferences (network wait,
     *  show-execution, haptics, run tracking, language, holidays) are kept. */
    suspend fun clearAllUserData() {
        context.dataStore.edit { p ->
            listOf(
                tokenUserKey, avatarKey, snapshotKey, rulesKey, logsKey,
                snapshotBackupKey, rulesBackupKey, logsBackupKey, // 损坏备份也属于前账户数据
                lastScanKey, runningKey
            ).forEach { p.remove(it) }
            listOf("repos", "rules", "logs").forEach { p.remove(orderKey(it)) }
        }
    }

    suspend fun setSelected(workflowId: Long, selected: Boolean) {
        context.dataStore.edit { prefs ->
            val current = readSnapshot(prefs)
            val workflows = current.workflows.map {
                if (it.id == workflowId) it.copy(selected = selected) else it
            }
            // 部分勾选也算受管理，refreshManaged 才会刷新该仓库；全部取消才 false。
            val repos = current.repos.map { repo ->
                val wfs = workflows.filter { it.repoId == repo.id }
                repo.copy(managed = wfs.any { it.selected })
            }
            prefs[snapshotKey] = json.encodeToString(current.copy(workflows = workflows, repos = repos))

            // when unchecking a workflow, drop rules that would have no workflow left
            // and trim the surviving rules' workflowIds/names so a cancelled workflow
            // is never dispatched by a still-valid rule.
            if (!selected) {
                val selectedIds = workflows.filter { it.selected }.map { it.id }.toSet()
                prefs[rulesKey] = json.encodeToString(pruneRulesToSurvivingWorkflows(prefs, selectedIds))
            }
        }
    }

    suspend fun setManaged(repoId: Long, managed: Boolean) {
        context.dataStore.edit { prefs ->
            val current = readSnapshot(prefs)
            val updated = current.copy(
                repos = current.repos.map {
                    if (it.id == repoId) it.copy(managed = managed) else it
                },
                workflows = current.workflows.map {
                    if (it.repoId == repoId) it.copy(selected = managed) else it
                }
            )
            prefs[snapshotKey] = json.encodeToString(updated)
            if (!managed) {
                val selectedIds = updated.workflows.filter { it.selected }.map { it.id }.toSet()
                prefs[rulesKey] = json.encodeToString(pruneRulesToSurvivingWorkflows(prefs, selectedIds))
            }
        }
    }

    /**
     * Light refresh for pull-to-refresh: update avatar/login and refresh workflows
     * only for already-managed repos. Does NOT enumerate all repos (that is scan()).
     */
    suspend fun refreshManaged(token: String): ApiResult<Int> {
        var failures = 0
        // refresh profile — a 401 must surface immediately, not be mistaken for
        // a successful refresh with a stale profile.
        when (val user = api.getCurrentUser(token)) {
            is ApiResult.Success -> saveUser(user.data.login, user.data.avatarUrl)
            is ApiResult.Error -> {
                if (user.isUnauthorized) return user
                failures++
            }
        }
        val current = snapshot.first()
        if (current.repos.isEmpty()) return ApiResult.Success(0)
        val managedRepos = current.repos.filter { it.managed }
        if (managedRepos.isEmpty()) return ApiResult.Success(0)

        val prevWf = current.workflows.associateBy { it.id }
        val refreshed = current.workflows.toMutableList()
        val successfulRepoIds = mutableSetOf<Long>()
        for (repo in managedRepos) {
            when (val wfResult = api.listWorkflows(token, repo.owner, repo.name)) {
                is ApiResult.Success -> {
                    successfulRepoIds.add(repo.id)
                    refreshed.removeAll { it.repoId == repo.id }
                    wfResult.data.forEach { wf ->
                        refreshed.add(wf.copy(repoId = repo.id, selected = prevWf[wf.id]?.selected ?: false))
                    }
                }
                is ApiResult.Error -> {
                    if (wfResult.isUnauthorized) return wfResult
                    failures++
                }
            }
        }
        context.dataStore.edit { prefs ->
            // Re-read the latest snapshot inside edit: a user may have toggled
            // selections while the network calls were in flight. Apply the fresh
            // workflow list but keep the newest selected/managed state.
            val latest = readSnapshot(prefs)
            val latestSelected = latest.workflows.associateBy { it.id }
            val merged = refreshed.map { wf ->
                wf.copy(selected = latestSelected[wf.id]?.selected ?: wf.selected)
            }
            val repos = latest.repos.map { r ->
                val managed = r.managed
                val hasWorkflows = merged.any { it.repoId == r.id }
                r.copy(managed = managed && (r.id !in successfulRepoIds || hasWorkflows))
            }
            prefs[snapshotKey] = json.encodeToString(latest.copy(repos = repos, workflows = merged, scannedAt = System.currentTimeMillis()))
            // Same rule cleanup as scan(): a workflow missing from a successfully
            // refreshed managed repo was really deleted. Drop rules left with no
            // workflow so a stale alarm cannot keep firing 404s.
            val survivingIds = merged.map { it.id }.toSet()
            // 按 repoId 同步规则里的仓库全名，改名后不能继续指向旧路径。
            prefs[rulesKey] = json.encodeToString(
                syncRuleRepoNames(pruneRulesToSurvivingWorkflows(prefs, survivingIds), repos)
            )
        }
        return ApiResult.Success(failures)
    }

    /** Scan repos and their workflows, preserving existing selection/managed state. */
    suspend fun scan(token: String): ApiResult<Int> {
        when (val reposResult = api.listOwnRepos(token)) {
            is ApiResult.Error -> return reposResult
            is ApiResult.Success -> {
                val freshRepos = reposResult.data
                val previous = snapshot.first()
                val prevRepoState = previous.repos.associateBy { it.id }
                val prevWfState = previous.workflows.associateBy { it.id }

                val mergedRepos = mutableListOf<RepoItem>()
                val mergedWorkflows = mutableListOf<WorkflowItem>()
                val successfulRepoIds = mutableSetOf<Long>()
                var failures = 0

                for (repo in freshRepos) {
                    val managed = prevRepoState[repo.id]?.managed ?: false
                    mergedRepos.add(repo.copy(managed = managed))

                    when (val wfResult = api.listWorkflows(token, repo.owner, repo.name)) {
                        is ApiResult.Success -> {
                            successfulRepoIds.add(repo.id)
                            // Success: this repo's workflow list is authoritative.
                            // Anything absent here was really removed upstream.
                            wfResult.data.forEach { wf ->
                                mergedWorkflows.add(
                                    wf.copy(
                                        repoId = repo.id,
                                        selected = prevWfState[wf.id]?.selected ?: false
                                    )
                                )
                            }
                        }
                        is ApiResult.Error -> {
                            // Failure is NOT proof of deletion — the repo still
                            // exists (it came from the successful repo list), we
                            // just could not read its workflows. Keep the previous
                            // items so rules/alarms stay valid; flag them so a
                            // later successful scan can decide. Without this, a
                            // transient network error orphans every rule on the repo.
                            failures++
                            previous.workflows.filter { it.repoId == repo.id }.forEach { old ->
                                mergedWorkflows.add(old)
                            }
                        }
                    }
                }

                context.dataStore.edit { prefs ->
                    // Preserve any selection/managed changes made while scanning.
                    val latest = readSnapshot(prefs)
                    val latestRepo = latest.repos.associateBy { it.id }
                    val latestWf = latest.workflows.associateBy { it.id }
                    val workflows = mergedWorkflows.map { w -> w.copy(selected = latestWf[w.id]?.selected ?: w.selected) }
                    val repos = mergedRepos.map { r ->
                        val managed = latestRepo[r.id]?.managed ?: r.managed
                        // A repo whose workflows were successfully read but are
                        // now empty cannot be "managed" any more.
                        val hasWorkflows = workflows.any { it.repoId == r.id }
                        r.copy(managed = managed && (r.id !in successfulRepoIds || hasWorkflows))
                    }
                    val scannedAt = System.currentTimeMillis()
                    prefs[snapshotKey] = json.encodeToString(ScanSnapshot(repos, workflows, scannedAt))
                    prefs[lastScanKey] = scannedAt

                    // A workflow missing from a SUCCESSFULLY fetched repo list was
                    // really deleted upstream. Drop rules that had no workflow left
                    // (same semantics as unchecking in the UI) so no stale alarm
                    // keeps firing 404s. Workflows kept due to a network failure
                    // remain in `workflows` and are never treated as deleted.
                    val survivingIds = workflows.map { it.id }.toSet()
                    // 扫描拿到最新仓库全名，按 repoId 同步规则，避免改名后仍用旧路径。
                    prefs[rulesKey] = json.encodeToString(
                        syncRuleRepoNames(pruneRulesToSurvivingWorkflows(prefs, survivingIds), repos)
                    )
                }
                return ApiResult.Success(failures)
            }
        }
    }

    suspend fun saveRule(rule: Rule) {
        context.dataStore.edit { prefs ->
            val current = readRules(prefs).toMutableList()
            val idx = current.indexOfFirst { it.id == rule.id }
            if (idx >= 0) current[idx] = rule else current.add(rule)
            prefs[rulesKey] = json.encodeToString(current)
        }
    }

    suspend fun deleteRule(id: String) {
        context.dataStore.edit { prefs ->
            val current = readRules(prefs).filterNot { it.id == id }
            prefs[rulesKey] = json.encodeToString(current)
        }
    }

    suspend fun setRuleEnabled(id: String, enabled: Boolean) {
        context.dataStore.edit { prefs ->
            val current = readRules(prefs).map {
                if (it.id == id) {
                    if (enabled) it.copy(status = com.lucas.tickhub.data.RuleStatus.ENABLED)
                    else it.copy(status = com.lucas.tickhub.data.RuleStatus.DISABLED, retryAt = null, retryPlannedAt = null, retryFailedWfIds = emptyList())
                } else it
            }
            prefs[rulesKey] = json.encodeToString(current)
        }
    }

    suspend fun removeRepo(repoId: Long) {
        context.dataStore.edit { prefs ->
            val current = readSnapshot(prefs)
            val wfIds = current.workflows.filter { it.repoId == repoId }.map { it.id }
            val updated = current.copy(
                repos = current.repos.filterNot { it.id == repoId },
                workflows = current.workflows.filterNot { it.repoId == repoId }
            )
            prefs[snapshotKey] = json.encodeToString(updated)
            // drop rules whose workflows belonged to this repo
            val kept = readRules(prefs).filter { rule ->
                rule.resolvedWorkflowIds().none { wfIds.contains(it) }
            }
            prefs[rulesKey] = json.encodeToString(kept)
        }
    }


    private fun preserveCorrupt(prefs: Preferences, backupKey: Preferences.Key<String>, raw: String) {
        if (prefs is androidx.datastore.preferences.core.MutablePreferences && prefs[backupKey].isNullOrBlank()) {
            prefs[backupKey] = raw
        }
    }

    private fun readSnapshot(prefs: Preferences): ScanSnapshot {
        val raw = prefs[snapshotKey] ?: return ScanSnapshot()
        return try {
            json.decodeFromString(raw)
        } catch (e: Exception) {
            preserveCorrupt(prefs, snapshotBackupKey, raw)
            com.lucas.tickhub.util.AppLogger.e("DataIntegrity", "snapshot JSON 损坏，已备份并降级")
            ScanSnapshot()
        }
    }

    private fun readRules(prefs: Preferences): List<Rule> {
        val raw = prefs[rulesKey] ?: return emptyList()
        return try {
            json.decodeFromString(raw)
        } catch (e: Exception) {
            preserveCorrupt(prefs, rulesBackupKey, raw)
            com.lucas.tickhub.util.AppLogger.e("DataIntegrity", "rules JSON 损坏，已备份并降级")
            emptyList()
        }
    }

    private fun readLogs(prefs: Preferences): List<TriggerLog> {
        val raw = prefs[logsKey] ?: return emptyList()
        return try {
            json.decodeFromString(raw)
        } catch (e: Exception) {
            preserveCorrupt(prefs, logsBackupKey, raw)
            com.lucas.tickhub.util.AppLogger.e("DataIntegrity", "logs JSON 损坏，已备份并降级")
            emptyList()
        }
    }
}
