package com.twinkletrim.app.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelsTest {
    @Test
    fun `Architecture parse handles aliases and casing`() {
        assertEquals(Architecture.COLONIAL, Architecture.parse("Georgian Colonial"))
        assertEquals(Architecture.MODERN, Architecture.parse("mid-century modern"))
        assertEquals(Architecture.MEDITERRANEAN, Architecture.parse("Spanish Revival"))
        assertEquals(Architecture.CAPE_COD, Architecture.parse("cape_cod"))
    }

    @Test
    fun `BuildingKind classifies residential vs commercial`() {
        assertEquals(BuildingKind.HOUSE, BuildingKind.of("house", null, 1800.0, 2))
        assertEquals(BuildingKind.MULTI_FAMILY, BuildingKind.of("apartments", null, 12000.0, 4))
        assertEquals(BuildingKind.OFFICE, BuildingKind.of("office", null, 8000.0, 3))
        assertEquals(BuildingKind.CIVIC, BuildingKind.of("church", null, 4000.0, 1))
        assertEquals(BuildingKind.HOUSE, BuildingKind.of("yes", null, 2000.0, 2))
    }

    @Test
    fun `Geocoder strips unit numbers and extracts house number`() {
        assertEquals("4200 Example Ave, Anytown, CA", Geocoder.buildingAddress("4200 Example Ave Apt 4B, Anytown, CA"))
        assertEquals("123 Main St", Geocoder.buildingAddress("123 Main St #12"))
        assertEquals("4200", Geocoder.houseNumber("4200 Example Ave"))
        assertEquals("12b", Geocoder.houseNumber("12B Baker St"))
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
    }

    @Test
    fun `bundled decor_catalog json is valid and all look itemIds exist`() {
        val candidates = listOf(
            File("src/main/assets/decor_catalog.json"),
            File("app/src/main/assets/decor_catalog.json"),
        )
        val file = candidates.firstOrNull { it.exists() }
        assertNotNull("decor_catalog.json not found from working dir", file)
        val catalog = json.decodeFromString(DecorCatalog.serializer(), file!!.readText())
        assertTrue(catalog.items.isNotEmpty())
        assertTrue(catalog.looks.isNotEmpty())
        val itemIds = catalog.items.map { it.id }.toSet()
        assertTrue("ext_cord must exist in catalog", "ext_cord" in itemIds)
        for (look in catalog.looks) {
            assertTrue("Look ${look.id} has no layers", look.layers.isNotEmpty())
            for (layer in look.layers) {
                assertTrue("Missing itemId ${layer.itemId} in look ${look.id}", layer.itemId in itemIds)
            }
        }
    }
}
