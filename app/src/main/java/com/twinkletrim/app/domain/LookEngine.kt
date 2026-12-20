package com.twinkletrim.app.domain

import com.twinkletrim.app.data.BomLine
import com.twinkletrim.app.data.CatalogRepository
import com.twinkletrim.app.data.DecorLook
import com.twinkletrim.app.data.Estimate
import com.twinkletrim.app.data.HouseProfile
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

data class RankedLook(val look: DecorLook, val score: Double, val reasons: List<String>)

object LookEngine {

    /** Rank looks for a house by architecture fit, body-color contrast and practicality. */
    fun rank(looks: List<DecorLook>, profile: HouseProfile, m: Measured, holiday: String = "christmas"): List<RankedLook> =
        looks.filter { it.holiday == holiday }.map { look ->
            var s = 0.0
            val why = mutableListOf<String>()
            if (profile.architecture.name in look.architectures) { s += 3.0; why += profile.architecture.label }
            if (profile.colorFamily.name in look.houseColors) { s += 2.0; why += profile.colorFamily.name.lowercase() + " siding" }
            val usesPorch = look.layers.any { it.surface == "COLUMNS" || it.surface == "PORCH" }
            if (usesPorch) s += if (m.hasPorch) 1.0 else -0.7
            if (look.layers.any { it.surface == "RAKES" || it.surface == "PEAK" } && !m.hasRakes) s -= 1.0
            if (look.id == "luminaria_hacienda" && !m.hasRakes) s += 0.8
            s += (3 - look.budgetTier) * 0.25 // gentle bias to bang-for-buck
            RankedLook(look, s, why)
        }.sortedByDescending { it.score }

    fun estimate(repo: CatalogRepository, look: DecorLook, m: Measured): Estimate = estimate(repo::item, look, m)

    /** Bill of materials for [look] on a house measured as [m]; [item] looks items up by id. */
    fun estimate(item: (String) -> com.twinkletrim.app.data.DecorItem?, look: DecorLook, m: Measured): Estimate {
        val lines = mutableListOf<BomLine>()
        for ((idx, layer) in look.layers.withIndex()) {
            val item = item(layer.itemId) ?: continue
            val prim = item.render.primitive
            val linear = item.coverageFt > 0.0
            var lengthFt: Double? = null
            val qty: Int = when (layer.surface) {
                "ROOFLINE", "EAVES", "RAKES", "PORCH" -> {
                    val ft = when (layer.surface) {
                        "ROOFLINE" -> m.rooflineFt
                        "EAVES" -> if (m.eaveFt > 0) m.eaveFt else m.rakeFt
                        "RAKES" -> if (m.rakeFt > 0) m.rakeFt else m.eaveFt
                        else -> m.porchFt
                    } * layer.density
                    if (ft <= 0.5) 0 else if (linear) {
                        lengthFt = ft; ceil(ft * 1.08 / item.coverageFt).toInt() // +8% for drops & corners
                    } else when (prim) {
                        "SPHERE" -> ceil(ft / 5.0).toInt()
                        "ORNAMENTS" -> ceil(ft / 12.0).toInt()
                        "BOW" -> ceil(ft / 4.0).toInt() + 1
                        else -> 1
                    }
                }
                "WINDOWS" -> {
                    val n = max(0, (m.windowPerimeters.size * layer.density).roundToInt())
                    if (linear && item.coverageFt > 1.0) {
                        val ft = m.windowPerimeters.take(n).sum()
                        lengthFt = ft; if (ft > 0) ceil(ft / item.coverageFt).toInt() else 0
                    } else n
                }
                "DOOR" -> if (linear && item.coverageFt > 1.0) {
                    lengthFt = m.doorPerimeter; ceil(m.doorPerimeter * 1.15 / item.coverageFt).toInt()
                } else 1
                "SHRUBS" -> m.shrubWidths.sumOf { w -> if (linear) ceil(w * 1.3 / item.coverageFt).toInt().coerceAtLeast(1) else 1 }
                "COLUMNS" -> m.columns
                "PEAK" -> if (m.peaks > 0) 1 else 0
                "FOCAL", "NONE" -> 1
                "WALL" -> m.wallSpots
                else -> 0
            }
            if (qty <= 0) continue
            val surf = layer.surface.lowercase()
            val existing = lines.indexOfFirst { it.item.id == item.id }
            if (existing >= 0) {
                val e = lines[existing]; val q = e.quantity + qty
                val mergedSurf = if (surf in e.surface.split(", ")) e.surface else e.surface + ", " + surf
                lines[existing] = e.copy(quantity = q, cost = q * item.priceUsd,
                    lengthFt = ((e.lengthFt ?: 0.0) + (lengthFt ?: 0.0)).takeIf { it > 0 }, surface = mergedSurf, layers = e.layers + idx)
            } else lines += BomLine(item, qty, lengthFt, qty * item.priceUsd, surf, listOf(idx))
        }
        val litZones = lines.count { it.item.watts > 0.0 && it.item.category != "ACCESSORY" }
        item("ext_cord")?.let { cord ->
            val q = max(1, ceil(litZones / 4.0).toInt())
            lines += BomLine(cord, q, null, q * cord.priceUsd, "power")
        }
        return Estimate(lines, lines.sumOf { it.cost }, lines.sumOf { it.item.watts * it.quantity }, m.rooflineFt, m.eaveFt, m.rakeFt)
    }
}
