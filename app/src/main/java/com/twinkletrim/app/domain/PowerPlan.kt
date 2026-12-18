package com.twinkletrim.app.domain

import com.twinkletrim.app.data.BomLine
import com.twinkletrim.app.data.Estimate
import com.twinkletrim.app.data.HolidaySpec
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.max

/**
 * How the display gets its power, from the shopping list alone (nothing about the home's wiring is known).
 * US numbers: a 15 A / 120 V outdoor circuit, loaded to 80% for a continuous load (NEC) = 1,440 W.
 */
data class PowerPlan(
    val watts: Double,
    val amps: Double,
    /** Separate household circuits the load needs (two outlets on one breaker count once). */
    val circuits: Int,
    /** Plug-in zones: each lit line of the list starts at an outlet or a cord. */
    val zones: Int,
    val hasTimer: Boolean,
    val hoursPerNight: Int,
    val nights: Int,
    val kwh: Double,
    /** Electricity cost for the season at [ratePerKwh]. */
    val cost: Double,
    val ratePerKwh: Double,
) {
    companion object {
        const val CIRCUIT_W = 1440.0
        const val VOLTS = 120.0
        /** US average residential price, an assumption shown in the sheet. */
        const val DEFAULT_RATE = 0.18
        /** Dusk to about 11 pm. */
        const val HOURS = 5

        fun of(est: Estimate, holiday: HolidaySpec, rate: Double = DEFAULT_RATE): PowerPlan {
            val lit = est.lines.filter { it.item.watts > 0 && it.item.category != "ACCESSORY" }
            val w = est.watts
            val nights = seasonNights(holiday)
            val kwh = w * HOURS * nights / 1000.0
            return PowerPlan(w, w / VOLTS, max(1, ceil(w / CIRCUIT_W).toInt()), lit.size,
                est.lines.any { it.item.id == "smart_plug_outdoor" || it.item.category == "SMART" }, HOURS, nights, kwh, kwh * rate, rate)
        }

        /** Nights in the holiday's window (a window may wrap the new year). */
        fun seasonNights(h: HolidaySpec): Int {
            val s = MonthDay.parse("--${h.start}"); val e = MonthDay.parse("--${h.end}")
            val start = s.atYear(2025); val end = e.atYear(if (e.isBefore(s)) 2026 else 2025)
            return ChronoUnit.DAYS.between(start, end).toInt() + 1
        }
    }
}

/** A per-house install order built from the measured runs: high work first, power last. */
object InstallGuide {
    data class Step(val title: String, val detail: String)

    private val ORDER = listOf("roofline", "eaves", "rakes", "peak", "focal", "wall", "windows", "door", "columns", "porch", "shrubs")

    fun steps(est: Estimate, power: PowerPlan): List<Step> {
        val out = mutableListOf(Step("Test on the ground", "Plug in every strand before it goes up and swap any that don't light; it's much easier than on a ladder."))
        val bySurface = est.lines.filter { it.item.category != "ACCESSORY" }
            .sortedBy { l -> l.surface.split(", ").minOf { s -> ORDER.indexOf(s).let { if (it < 0) 99 else it } } }
        val high = bySurface.any { l -> l.surface.split(", ").any { it in setOf("roofline", "eaves", "rakes", "peak") } }
        if (high) out += Step("Ladder safety", "Work with a spotter, keep the ladder 1 ft out for every 4 ft up, and keep all lights at least 10 ft from overhead power lines.")
        for (l in bySurface) out += step(l)
        val cords = est.lines.firstOrNull { it.item.id == "ext_cord" }?.quantity ?: 0
        out += Step("Power",
            "Run ${power.zones} plug-in zone${if (power.zones == 1) "" else "s"}" + (if (cords > 0) " with $cords outdoor cord${if (cords == 1) "" else "s"}" else "") +
                " into GFCI outdoor outlets. ${"%,.0f".format(power.watts)} W needs ${power.circuits} circuit${if (power.circuits == 1) "" else "s"}" +
                (if (power.circuits > 1) ": use outlets on different breakers." else ".") + " Keep plug connections off the ground and covered.")
        out += Step(if (power.hasTimer) "Schedule" else "Timer",
            if (power.hasTimer) "Set the smart plug to switch on at sunset and off at 11 pm."
            else "Add an outdoor timer (dusk to 11 pm) so the lights never stay on all night.")
        return out
    }

    private fun step(l: BomLine): Step {
        val where = l.surface.replace("roofline", "roofline").replace(", ", " and ")
        val run = l.lengthFt?.let { " along ${it.toInt()} ft of $where" } ?: " on the $where"
        val how = l.item.mount.takeIf { it.isNotBlank() }?.let { " Mount: ${it.replaceFirstChar(Char::lowercase)}." } ?: ""
        val qty = "${l.quantity} × ${l.item.name.substringBefore(" (")}"
        return Step(where.replaceFirstChar(Char::uppercase), "$qty$run.$how")
    }
}
