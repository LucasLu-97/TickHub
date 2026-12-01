package com.luxxcas.tickhub.domain

import com.luxxcas.tickhub.data.HolidayDay
import com.luxxcas.tickhub.data.HolidayYearData
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HolidayRulesTest {

    private fun day(date: String, isOffDay: Boolean) =
        HolidayDay(name = "test", date = date, isOffDay = isOffDay)

    private fun data(vararg days: HolidayDay) = HolidayYearData(2026, days.toList())

    @Test
    fun `makeup Saturday with isOffDay false counts as workday not holiday`() {
        // 2026-10-10 是周六，但 isOffDay=false 表示调休补班。
        val data = data(day("2026-10-10", false))
        val makeupSaturday = LocalDate.of(2026, 10, 10)
        assertTrue(HolidayRules.isLegalWorkday(data, makeupSaturday))
        assertFalse(HolidayRules.isLegalHoliday(data, makeupSaturday))
    }

    @Test
    fun `data present but no matching entry is not a holiday even on weekend`() {
        // 有数据但条目只覆盖 10-01；10-03 周六无条目，不能回退成周末放假。
        val data = data(day("2026-10-01", true))
        val unlistedSaturday = LocalDate.of(2026, 10, 3)
        assertFalse(HolidayRules.isLegalHoliday(data, unlistedSaturday))
        // 对照：数据里明确标记 isOffDay=true 的日期仍是假日。
        assertTrue(HolidayRules.isLegalHoliday(data, LocalDate.of(2026, 10, 1)))
    }

    @Test
    fun `empty data uses ordinary weekday calendar`() {
        val empty = data()
        assertTrue(HolidayRules.isLegalWorkday(empty, LocalDate.of(2026, 10, 8))) // 周四
        assertFalse(HolidayRules.isLegalWorkday(empty, LocalDate.of(2026, 10, 10))) // 周六
        assertFalse(HolidayRules.isLegalHoliday(empty, LocalDate.of(2026, 10, 8))) // 周四不是假日
    }

    @Test
    fun `empty data falls back to weekends as holidays`() {
        val empty = data()
        assertTrue(HolidayRules.isLegalHoliday(empty, LocalDate.of(2026, 10, 10))) // 周六
        assertTrue(HolidayRules.isLegalHoliday(empty, LocalDate.of(2026, 10, 11))) // 周日
    }
}
