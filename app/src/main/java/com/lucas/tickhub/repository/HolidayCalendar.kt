package com.lucas.tickhub.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lucas.tickhub.data.HolidayYearData
import com.lucas.tickhub.network.ApiResult
import com.lucas.tickhub.network.GitHubApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.time.LocalDate

private val Context.holidayDataStore by preferencesDataStore(name = "tickhub_holidays")
/** Persist all fetched years as one JSON array so current+next year can coexist. */
private val KEY_HOLIDAY_DATA = stringPreferencesKey("holiday_data_json")
private val KEY_HOLIDAY_FETCHED_FOR = stringPreferencesKey("holiday_fetched_years") // "2026,2027"

/**
 * Chinese statutory holiday calendar. Data source: NateScarlet/holiday-cn,
 * which is generated from the State Council official notices.
 * - isOffDay = true  -> statutory holiday / day off
 * - isOffDay = false -> makeup working day (weekend that must work)
 *
 * No bundled data: the user must opt in once, then the app refreshes yearly.
 * GitHub on startup so new years don't require an app release.
 */
object HolidayCalendar {

    private val json = Json { ignoreUnknownKeys = true }

    // 进程缓存带版本号：每次成功写盘 +1。读缓存命中后不再重复读 DataStore；
    // 写盘与回填在同一把锁内完成，refresh 成功后 load 立即看到新值且不会竞态。
    private data class Cache(val version: Long, val data: List<HolidayYearData>)
    private val cacheMutex = Mutex()
    private var cache: Cache? = null

    // 供无 Context 参数的一次性读取使用；由 Application / Repository 初始化。
    @Volatile
    private var appContext: Context? = null
    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    private suspend fun readFromDisk(context: Context): MutableList<HolidayYearData> {
        val raw = context.holidayDataStore.data.first()[KEY_HOLIDAY_DATA]
        if (raw.isNullOrBlank()) return mutableListOf()
        return try {
            json.decodeFromString<List<HolidayYearData>>(raw).toMutableList()
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    private suspend fun readAll(context: Context): MutableList<HolidayYearData> = cacheMutex.withLock {
        cache?.let { return@withLock it.data.toMutableList() }
        // 缓存未命中：在锁内读盘并回填，避免并发刷新时旧快照覆盖新值。
        val fromDisk = readFromDisk(context)
        cache = Cache((cache?.version ?: 0L) + 1, fromDisk)
        fromDisk.toMutableList()
    }

    /**
     * 一次读取返回 [year, year+1] 两年数据；缺失的年份返回空数据，
     * 由调用方按普通日历兜底。用进程缓存避免重复读盘。
     */
    suspend fun loadYears(context: Context, year: Int): Map<Int, HolidayYearData> {
        val all = readAll(context)
        return listOf(year, year + 1).associateWith { y ->
            all.firstOrNull { it.year == y } ?: HolidayYearData(y, emptyList())
        }
    }

    /** 调度侧便捷入口：使用进程初始化时保存的 Context。 */
    suspend fun loadYears(year: Int): Map<Int, HolidayYearData> {
        val ctx = appContext
        if (ctx == null) return listOf(year, year + 1).associateWith { HolidayYearData(it, emptyList()) }
        return loadYears(ctx, year)
    }

    suspend fun load(context: Context, year: Int): HolidayYearData {
        val found = readAll(context).firstOrNull { it.year == year }
        // No bundled fallback: holiday data only exists after the user opts in
        // and a refresh succeeds. Without it the rule probes instead of guessing.
        return found ?: HolidayYearData(year, emptyList())
    }

    /** Result of a holiday-data refresh, surfaced to the user via notification. */
    data class RefreshResult(val ok: Boolean, val years: List<Int>)

    /**
     * Fetch current + next year holiday data only. Next-year notices are not
     * always published early; when unavailable that year falls back to the
     * ordinary calendar instead of being probed forever. A year is fetched at
     * most once (persisted in fetched-years) unless forced. Years are merged
     * by year key, so no adjacent conflicts.
     */
    suspend fun refresh(context: Context, force: Boolean = false): RefreshResult {
        val today = LocalDate.now()
        val nowYear = today.year
        // 只维护当年+明年；明年未发布时按普通日历日处理，不再尝试 year+2。
        val targets = listOf(nowYear, nowYear + 1)
        val prefs = context.holidayDataStore.data.first()
        val fetched = (prefs[KEY_HOLIDAY_FETCHED_FOR] ?: "").split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val all = readAll(context)
        var changed = false
        val fetchedYears = mutableSetOf<String>()
        val successYears = mutableListOf<Int>()
        val api = GitHubApi()
        for (year in targets) {
            if (!force && fetched.contains(year.toString()) && all.any { it.year == year && it.days.isNotEmpty() }) {
                successYears.add(year) // already have this year, no network needed
                continue
            }
            when (val result = api.fetchHolidayYear(year)) {
                is ApiResult.Success -> {
                    val data = result.data
                    if (data.days.isEmpty()) {
                        // 200 OK with an empty payload is not usable data.
                        continue
                    }
                    val idx = all.indexOfFirst { it.year == year }
                    if (idx >= 0) all[idx] = data else all.add(data)
                    fetchedYears.add(year.toString()) // only mark SUCCESS years
                    successYears.add(year)
                    changed = true
                }
                is ApiResult.Error -> { /* next year may not be published yet, ignore */ }
            }
        }
        if (changed) {
            // Prune stale years on every successful refresh: only current+next
            // year are used; older/beyond years fall back to ordinary calendar.
            val keepRange = (nowYear..nowYear + 1)
            val pruned = all.filter { it.year in keepRange }
            val newFetched = (fetched + fetchedYears)
                .filter { it.toIntOrNull() in keepRange }
                .joinToString(",")
            // 写盘与缓存回填共用同一把锁：refresh 返回后任何 load 都能立刻
            // 看到新版本，也不会出现“写盘成功但缓存还是旧值”的窗口。
            cacheMutex.withLock {
                context.holidayDataStore.edit { p ->
                    p[KEY_HOLIDAY_DATA] = json.encodeToString(pruned)
                    p[KEY_HOLIDAY_FETCHED_FOR] = newFetched
                }
                cache = Cache((cache?.version ?: 0L) + 1, pruned)
            }
        }
        // ok = at least the CURRENT year has usable data (next year may be unpublished
        // until mid-December — that alone is not a failure worth notifying).
        val haveCurrent = successYears.contains(nowYear) ||
            all.any { it.year == nowYear && it.days.isNotEmpty() }
        return RefreshResult(ok = haveCurrent, years = successYears.distinct())
    }

    /** Is this date a statutory working day (includes makeup work weekends)? */
    fun isLegalWorkday(data: HolidayYearData, date: LocalDate): Boolean {
        val entry = data.days.firstOrNull { it.date == date.toString() }
        if (entry != null) return !entry.isOffDay // makeup workday (isOffDay=false) is a workday
        return date.dayOfWeek.value <= 5
    }

    /** Is this date a statutory holiday (day off)? When that year's data has
     *  not been published yet, fall back to the ordinary calendar: weekends
     *  are off days. A year with data but no matching entry is NOT a holiday. */
    fun isLegalHoliday(data: HolidayYearData, date: LocalDate): Boolean {
        if (data.days.isEmpty()) return date.dayOfWeek.value > 5
        val entry = data.days.firstOrNull { it.date == date.toString() }
        return entry?.isOffDay == true
    }

}
