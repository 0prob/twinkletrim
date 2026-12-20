package com.twinkletrim.app.domain

import com.twinkletrim.app.data.Architecture
import com.twinkletrim.app.data.BuildingKind
import com.twinkletrim.app.data.ColorFamily
import com.twinkletrim.app.data.DecorLook
import com.twinkletrim.app.data.FrontWing
import com.twinkletrim.app.data.HouseProfile
import com.twinkletrim.app.data.LookLayer
import com.twinkletrim.app.data.Outbuilding
import com.twinkletrim.app.data.RoofType
import com.twinkletrim.app.data.MappedTree
import com.twinkletrim.app.data.SeenBox
import com.twinkletrim.app.data.SeenFacade
import com.twinkletrim.app.data.SeenShrub
import com.twinkletrim.app.render.House3DBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HouseAndLookTest {
    @Test
    fun `House3DBuilder builds all architectures without errors`() {
        for (arch in Architecture.entries) {
            for (roof in listOf(RoofType.GABLE, RoofType.HIP, RoofType.FLAT)) {
                val p = HouseProfile(
                    address = "100 Test St",
                    location = null,
                    stories = 2,
                    roofType = roof,
                    architecture = arch,
                    styleKnown = true,
                    frontWings = listOf(FrontWing(0.6f, 0.95f, 8f)),
                    outbuildings = listOf(
                        Outbuilding(listOf(-20f to -10f, -5f to -10f, -5f to 5f, -20f to 5f), garage = true, doorToward = -12f to 5f),
                        Outbuilding(listOf(0f to 0f), garage = false, doorToward = null), // degenerate outline should be skipped safely
                    ),
                )
                val h = House3DBuilder.build(p)
                assertTrue(h.faces.isNotEmpty())
                val m = Measured.of(h)
                assertTrue(m.rooflineFt > 0.0)
            }
        }
    }

    @Test
    fun `LargeBuilding builds non-house structures with parapet and no invented openings`() {
        val p = HouseProfile(
            address = "500 Market St",
            location = null,
            frontWidthFt = 100.0,
            depthFt = 60.0,
            stories = 5,
            kind = BuildingKind.OFFICE,
            architecture = Architecture.COMMERCIAL,
        )
        val h = House3DBuilder.build(p)
        assertTrue(h.faces.isNotEmpty())
        assertTrue(h.eaves.isNotEmpty())
        assertTrue(h.doors.isEmpty())
        assertTrue(h.windows.isEmpty())
    }

    @Test
    fun `LookEngine rank prefers matching architecture and color`() {
        val profile = HouseProfile(
            address = "1 Farm Rd",
            location = null,
            architecture = Architecture.FARMHOUSE,
            colorFamily = ColorFamily.WHITE,
            hasPorch = true,
            styleKnown = true,
        )
        val m = Measured.of(House3DBuilder.build(profile))
        val match = DecorLook("farm", "Farm", "", "", emptyList(), 2, listOf("FARMHOUSE"), listOf("WHITE"), listOf(LookLayer("c9", "ROOFLINE")))
        val other = DecorLook("mod", "Mod", "", "", emptyList(), 2, listOf("MODERN"), listOf("DARK"), listOf(LookLayer("c9", "ROOFLINE")))
        val ranked = LookEngine.rank(listOf(other, match), profile, m)
        assertEquals("farm", ranked.first().look.id)
    }

    @Test
    fun `Measured reports zero porchFt when house has no porch`() {
        val p = HouseProfile(address = "10 Plain St", location = null, hasPorch = false, styleKnown = false)
        val m = Measured.of(House3DBuilder.build(p))
        assertEquals(0.0, m.porchFt, 1e-6)
    }

    @Test
    fun `House3DBuilder handles narrow garage wing and hipped ranch with garage`() {
        val narrowWing = HouseProfile(
            address = "12 Narrow Wing Ln",
            location = null,
            frontWidthFt = 50.0,
            frontWings = listOf(FrontWing(0.72f, 0.98f, 6f)),
            garageU = 0.85f,
            hasGarage = true,
            styleKnown = true,
        )
        val h1 = House3DBuilder.build(narrowWing)
        assertTrue(h1.garages.isNotEmpty())

        val hipRanch = HouseProfile(
            address = "14 Hip Ranch Rd",
            location = null,
            architecture = Architecture.RANCH,
            roofType = RoofType.HIP,
            hasGarage = true,
            styleKnown = true,
        )
        // a record says "garage" but nothing says where: no door is invented
        val h2 = House3DBuilder.build(hipRanch)
        assertTrue(h2.garages.isEmpty())
    }

    @Test
    fun `real house with no photo shows no invented windows, doors, shrubs or porch`() {
        for (arch in Architecture.entries) {
            val h = House3DBuilder.build(HouseProfile(address = "1 Real St", location = null, stories = 2, architecture = arch, styleKnown = true, hasPorch = true))
            assertTrue(arch.name, h.windows.isEmpty() && h.doors.isEmpty() && h.garages.isEmpty() && h.shrubs.isEmpty() && h.columns.isEmpty())
        }
    }

    @Test
    fun `photo-seen openings, shrubs and mapped trees are placed where seen`() {
        val seen = SeenFacade(
            windows = listOf(SeenBox(.1f, .2f, .12f, .4f), SeenBox(.1f, .2f, .6f, .9f), SeenBox(.1f, .2f, 1.1f, 1.6f)), // last one is above the eave: not placeable
            doors = listOf(SeenBox(.45f, .52f, 0f, .75f)),
            garageDoors = listOf(SeenBox(.7f, .95f, 0f, .8f)),
            shrubs = listOf(SeenShrub(.3f, .04f, .3f)),
        )
        val p = HouseProfile(address = "2 Seen St", location = null, frontWidthFt = 50.0, stories = 2, seen = seen,
            trees = listOf(MappedTree(-30f, 25f, 30f, 18f, false)))
        val h = House3DBuilder.build(p)
        assertEquals(2, h.windows.size)
        assertEquals(1, h.doors.size)
        assertEquals(1, h.garages.size)
        assertEquals(1, h.shrubs.size)
        assertEquals(1, h.trees.size)
        val door = h.doors.first(); val cx = (door.pts[0].x + door.pts[1].x) / 2
        assertEquals(-25f + .485f * 50f, cx, .5f)
    }

    @Test
    fun `LookEngine estimate tracks layer indices and avoids duplicate merged surface names`() {
        val item = com.twinkletrim.app.data.DecorItem(
            id = "c9", name = "C9", category = "ROOFLINE", description = "", whyBuy = "",
            priceUsd = 20.0, unit = "strand", coverageFt = 25.0, watts = 5.0, lifespanSeasons = 5,
            mount = "", searchQuery = "", render = com.twinkletrim.app.data.RenderSpec("STRING"), colors = listOf("#FFF"),
        )
        val look = DecorLook(
            id = "dup", name = "Dup", tagline = "", description = "", palette = emptyList(), budgetTier = 1,
            architectures = emptyList(), houseColors = emptyList(),
            layers = listOf(LookLayer("c9", "ROOFLINE"), LookLayer("c9", "ROOFLINE"), LookLayer("c9", "PORCH")),
        )
        val m = Measured(30.0, 20.0, 15.0, emptyList(), 17.0, emptyList(), 0, 0, 0, true, true)
        val est = LookEngine.estimate({ if (it == "c9") item else null }, look, m)
        assertEquals(1, est.lines.size)
        assertEquals(listOf(0, 1, 2), est.lines[0].layers)
        assertEquals("roofline, porch", est.lines[0].surface)
    }
}
