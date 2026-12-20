package com.twinkletrim.app.domain

import com.twinkletrim.app.data.HolidaySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SeasonStartTest {
    private val specs = listOf(
        HolidaySpec.CHRISTMAS,
        HolidaySpec("halloween", "Halloween", start = "09-15", end = "10-31"),
        HolidaySpec("july4", "Fourth of July", start = "06-15", end = "07-05"),
    )

    private fun next(d: String) = Holidays.nextStart(LocalDate.parse(d), specs)!!.let { it.first.id to it.second.toString() }

    @Test
    fun `the reminder goes out for the next season to open`() {
        assertEquals("july4" to "2027-06-15", next("2026-12-20"))   // mid-Christmas: Christmas isn't announced again
        assertEquals("halloween" to "2027-09-15", next("2027-07-01"))
        assertEquals("christmas" to "2027-11-01", next("2027-09-15")) // Halloween's own start day: the next one
        assertEquals("halloween" to "2027-09-15", next("2027-09-14"))
        assertEquals("july4" to "2027-06-15", next("2027-01-01"))
    }

    @Test
    fun `no seasons means no reminder`() {
        assertNull(Holidays.nextStart(LocalDate.parse("2026-12-20"), emptyList()))
    }
}
