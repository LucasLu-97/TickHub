package com.luxxcas.tickhub.domain

import com.luxxcas.tickhub.data.HolidayYearData
import java.time.LocalDate

/**
 * 法定节假日判定的纯规则（无 Android / DataStore 依赖，JVM 可测）。
 * - isOffDay = true  -> 法定假日 / 休息日
 * - isOffDay = false -> 调休补班的工作日（周末也要上班）
 *
 * 数据缺失时按普通日历兜底；有数据但当年无匹配条目时不猜假日。
 */
object HolidayRules {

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
