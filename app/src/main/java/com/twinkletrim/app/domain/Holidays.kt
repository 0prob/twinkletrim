package com.twinkletrim.app.domain

import com.twinkletrim.app.data.HolidaySpec
import java.time.LocalDate
import java.time.MonthDay

/** Which decorating season a date belongs to. */
object Holidays {
    private fun md(s: String): MonthDay = MonthDay.parse("--$s")

    /** True when [day] falls in the spec's window; windows may wrap the new year (Nov 1 – Jan 6). */
    fun contains(h: HolidaySpec, day: MonthDay): Boolean {
        val start = md(h.start); val end = md(h.end)
        return if (!start.isAfter(end)) !day.isBefore(start) && !day.isAfter(end)
        else !day.isBefore(start) || !day.isAfter(end)
    }

    /**
     * The season to open the app in: the one in progress, else the next one to start, so people
     * planning ahead (the bulk of decor shopping is 2–6 weeks out) land on what they're shopping for.
     */
    fun forDate(date: LocalDate, specs: List<HolidaySpec>): HolidaySpec {
        if (specs.isEmpty()) return HolidaySpec.CHRISTMAS
        val day = MonthDay.from(date)
        specs.firstOrNull { contains(it, day) }?.let { return it }
        return specs.minBy { h ->
            val s = md(h.start).atYear(date.year).let { if (it.isBefore(date)) md(h.start).atYear(date.year + 1) else it }
            s.toEpochDay() - date.toEpochDay()
        }
    }

    /**
     * The next season to begin strictly after [date] and the day it begins: when the "your house is ready"
     * reminder goes out. A season already running isn't announced again.
     */
    fun nextStart(date: LocalDate, specs: List<HolidaySpec>): Pair<HolidaySpec, LocalDate>? = specs.map { h ->
        val s = md(h.start)
        h to s.atYear(date.year).let { if (it.isAfter(date)) it else s.atYear(date.year + 1) }
    }.minByOrNull { it.second.toEpochDay() }
}
