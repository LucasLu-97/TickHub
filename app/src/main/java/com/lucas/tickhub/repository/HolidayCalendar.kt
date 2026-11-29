package com.lucas.tickhub.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lucas.tickhub.data.HolidayYearData
import com.lucas.tickhub.network.ApiResult
import com.lucas.tickhub.network.GitHubApi
import kotlinx.coroutines.flow.first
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

    private suspend fun readAll(context: Context): MutableList<HolidayYearData> {
        val raw = context.holidayDataStore.data.first()[KEY_HOLIDAY_DATA]
        if (raw.isNullOrBlank()) return mutableListOf()
        return try {
            json.decodeFromString<List<HolidayYearData>>(raw).toMutableList()
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    /** 每次都从 DataStore 读，不保留内存缓存：refresh 写入后 load 立即看到新值，
     *  彻底消除 refresh/load 的缓存竞态，无需额外加锁。 */
    suspend fun load(context: Context, year: Int): HolidayYearData {
        val found = readAll(context).firstOrNull { it.year == year }
        // No bundled fallback: holiday data only exists after the user opts in
        // and a refresh succeeds. Without it the rule probes instead of guessing.
        return found ?: HolidayYearData(year, emptyList())
    }

    /** Result of a holiday-data refresh, surfaced to the user via notification. */
    data class RefreshResult(val ok: Boolean, val years: List<Int>)

    /**
     * Fetch current + next year holiday data (in December also year+2). Next-year
     * notices are usually published by early December, so we attempt them but
     * tolerate failure. A year is fetched at most once (persisted in fetched-years)
     * unless forced. Years are merged by year key, so no adjacent conflicts.
     */
    suspend fun refresh(context: Context, force: Boolean = false): RefreshResult {
        val today = LocalDate.now()
        val nowYear = today.year
        // 12 月多试 year+2：computeNextFire 的 400 天扫描在年末能走到 year+2，
        // 加载窗口是 year-1..year+2，这里对齐；拉取失败照旧 tolerated。
        val targets = if (today.monthValue == 12) {
            listOf(nowYear, nowYear + 1, nowYear + 2)
        } else listOf(nowYear, nowYear + 1)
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
            // Prune stale years on every successful refresh. computeNextFire only
            // ever reads year-1..year+2, so older years are pure accumulated cache.
            // computeNextFire loads year-1..year+2, so keep the same window;
            // dropping year+2 would silently fall back to Mon-Fri in a late
            // December 400-day scan.
            val keepRange = (nowYear - 1..nowYear + 2)
            val pruned = all.filter { it.year in keepRange }
            val newFetched = (fetched + fetchedYears)
                .filter { it.toIntOrNull() in keepRange }
                .joinToString(",")
            context.holidayDataStore.edit { p ->
                p[KEY_HOLIDAY_DATA] = json.encodeToString(pruned)
                p[KEY_HOLIDAY_FETCHED_FOR] = newFetched
            }
            // 无内存缓存：写盘后下一次 load 自然读到最新数据。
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

    /** Is this date a statutory holiday (day off)? */
    fun isLegalHoliday(data: HolidayYearData, date: LocalDate): Boolean {
        val entry = data.days.firstOrNull { it.date == date.toString() }
        return entry?.isOffDay == true
    }

}
