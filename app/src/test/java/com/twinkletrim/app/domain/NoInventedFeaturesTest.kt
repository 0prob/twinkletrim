package com.twinkletrim.app.domain

import com.twinkletrim.app.data.Architecture
import com.twinkletrim.app.data.FrontWing
import com.twinkletrim.app.data.HouseProfile
import com.twinkletrim.app.data.RoofType
import com.twinkletrim.app.render.DecalKind
import com.twinkletrim.app.render.FaceKind
import com.twinkletrim.app.render.House3D
import com.twinkletrim.app.render.House3DBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * The product rule "nothing is invented", checked over thousands of generated houses: a real house (not the
 * demo) shows only what a source reported. With no photo reading and no mapped doors, garages, driveways,
 * outbuildings or trees, it has no openings, porch, shrubs, chimney or style trim; and fields that are only
 * guesses (architecture style, a record's garage/porch flags) change nothing about its shape.
 * Wall motif spots are not checked: they're where decor hangs on a measured wall, not part of the house.
 */
class NoInventedFeaturesTest {
    private val houseStyles = Architecture.entries.filter { it !in setOf(Architecture.APARTMENT, Architecture.COMMERCIAL, Architecture.CIVIC) }

    /** A real house with measured size, stories, roof and wings, but nothing seen in a photo or mapped on it. */
    private fun unseenHouse(rnd: Random) = HouseProfile(
        address = "${rnd.nextInt(9999)} Generated St",
        location = null,
        frontWidthFt = 18.0 + rnd.nextDouble() * 122,
        depthFt = 16.0 + rnd.nextDouble() * 74,
        stories = 1 + rnd.nextInt(3),
        roofType = RoofType.entries[rnd.nextInt(RoofType.entries.size)],
        roofPitch = 0.15 + rnd.nextDouble() * 1.2,
        architecture = houseStyles[rnd.nextInt(houseStyles.size)],
        hasGarage = rnd.nextBoolean(),
        hasPorch = rnd.nextBoolean(),
        styleKnown = rnd.nextBoolean(),
        frontWings = List(rnd.nextInt(3)) { i ->
            val u0 = i * 0.5f + rnd.nextFloat() * 0.25f
            FrontWing(u0, (u0 + 0.1f + rnd.nextFloat() * 0.3f).coerceAtMost(1f), 3f + rnd.nextFloat() * 27f)
        },
    )

    private fun invented(h: House3D): List<String> = buildList {
        if (h.windows.isNotEmpty()) add("${h.windows.size} windows")
        if (h.doors.isNotEmpty()) add("${h.doors.size} doors")
        if (h.garages.isNotEmpty()) add("${h.garages.size} garage doors")
        if (h.shrubs.isNotEmpty()) add("${h.shrubs.size} shrubs")
        if (h.columns.isNotEmpty()) add("${h.columns.size} porch columns")
        if (h.porchBeams.isNotEmpty()) add("${h.porchBeams.size} porch beams")
        if (h.trees.isNotEmpty()) add("${h.trees.size} trees")
        if (h.driveways.isNotEmpty()) add("${h.driveways.size} driveways")
        if (h.showcase) add("showcase styling")
        h.faces.filter { it.kind == FaceKind.CHIMNEY || it.kind == FaceKind.PORCH }.groupingBy { it.kind }.eachCount().forEach { (k, n) -> add("$n $k faces") }
        val guessedDecals = setOf(DecalKind.WINDOW, DecalKind.DOOR, DecalKind.GARAGE, DecalKind.SHUTTER, DecalKind.TIMBER)
        h.faces.flatMap { it.decals }.filter { it.kind in guessedDecals }.groupingBy { it.kind }.eachCount().forEach { (k, n) -> add("$n $k decals") }
    }

    /** The shape alone: every face's corners, eaves, rakes and gable peaks (colours left out). */
    private fun shape(h: House3D): List<Any> = listOf(
        h.faces.map { it.kind to it.pts }, h.eaves.map { it.pts }, h.rakes.map { it.pts }, h.peaks.map { it.p }, h.heightFt,
    )

    @Test
    fun `a real house with nothing seen or mapped gets nothing invented`() {
        val rnd = Random(20261220)
        repeat(3000) {
            val p = unseenHouse(rnd)
            val found = invented(House3DBuilder.build(p))
            assertTrue("$p\ninvented: $found", found.isEmpty())
        }
    }

    @Test
    fun `guessed style, garage and porch flags don't change a real house's shape`() {
        val rnd = Random(1224)
        repeat(500) {
            val p = unseenHouse(rnd)
            val base = shape(House3DBuilder.build(p.copy(architecture = Architecture.RANCH, hasGarage = false, hasPorch = false, styleKnown = false)))
            for (arch in houseStyles) for (garage in listOf(false, true)) for (porch in listOf(false, true)) {
                val v = p.copy(architecture = arch, hasGarage = garage, hasPorch = porch, styleKnown = true)
                assertEquals("$arch garage=$garage porch=$porch changed the shape of\n$p", base, shape(House3DBuilder.build(v)))
            }
        }
    }

    @Test
    fun `the demo house is the one place style details appear`() {
        val p = HouseProfile(address = "Demo", location = null, stories = 2, architecture = Architecture.COLONIAL, hasPorch = true, styleKnown = true, showcase = true)
        assertTrue(invented(House3DBuilder.build(p)).isNotEmpty())
    }
}
