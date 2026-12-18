package com.twinkletrim.app.data

import kotlinx.serialization.Serializable

// ---------------------------------------------------------------- Catalog ("database")

@Serializable
data class DecorCatalog(
    val version: Int,
    val updated: String,
    val notes: String = "",
    val items: List<DecorItem>,
    val looks: List<DecorLook>,
    /** Seasons the catalog decorates for. Older catalogs without this field are Christmas-only. */
    val holidays: List<HolidaySpec> = listOf(HolidaySpec.CHRISTMAS),
)

/**
 * A decorating season. Its window is month-day bounds (inclusive, "MM-DD"); a window may wrap the
 * new year. [sky] picks the ambient effect ("SNOW", "BATS", "FIREWORKS", "NONE") and [ground] the lawn
 * ("SNOW" or "GRASS"); [glyph] is the picker icon.
 */
@Serializable
data class HolidaySpec(
    val id: String,
    val name: String,
    val tagline: String = "",
    val start: String,
    val end: String,
    val sky: String = "NONE",
    val ground: String = "GRASS",
    val glyph: String = "STAR",
) {
    companion object {
        val CHRISTMAS = HolidaySpec("christmas", "Christmas", "Deck the Walls", "11-01", "01-06", sky = "SNOW", ground = "SNOW", glyph = "TREE")
    }
}

@Serializable
data class RenderSpec(
    val primitive: String,
    val spacing: Float = 1f,
    val bulbSize: Float = 1f,
    val glow: Float = 1f,
    val drop: Float = 1f,
    val twinkle: Boolean = false,
    val pattern: String? = null,
    val points: Int = 5,
)

@Serializable
data class DecorItem(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val whyBuy: String,
    val priceUsd: Double,
    val unit: String,
    val coverageFt: Double,
    val watts: Double,
    val lifespanSeasons: Int,
    val mount: String,
    val searchQuery: String,
    val render: RenderSpec,
    val colors: List<String>,
    val buySources: List<BuySource> = emptyList(),
)

@Serializable
data class BuySource(val retailer: String, val url: String, val note: String = "")

@Serializable
data class LookLayer(
    val itemId: String,
    val surface: String,
    val density: Float = 1f,
    val colorsOverride: List<String>? = null,
)

@Serializable
data class DecorLook(
    val id: String,
    val name: String,
    val tagline: String,
    val description: String,
    val palette: List<String>,
    val budgetTier: Int,
    val architectures: List<String>,
    val houseColors: List<String>,
    val layers: List<LookLayer>,
    /** [HolidaySpec.id] this look belongs to. */
    val holiday: String = "christmas",
)

// ---------------------------------------------------------------- Property

enum class Architecture(val label: String) {
    COLONIAL("Colonial"), RANCH("Ranch"), CRAFTSMAN("Craftsman"), CAPE_COD("Cape Cod"),
    VICTORIAN("Victorian"), TUDOR("Tudor"), MODERN("Modern"), CONTEMPORARY("Contemporary"),
    FARMHOUSE("Farmhouse"), MEDITERRANEAN("Mediterranean / Spanish"), SPLIT_LEVEL("Split-level"),
    TOWNHOUSE("Townhouse"), COTTAGE("Cottage"), BUNGALOW("Bungalow"), A_FRAME("A-frame"),
    APARTMENT("Apartment building"), COMMERCIAL("Commercial"), CIVIC("Civic / institutional");

    companion object {
        fun parse(s: String?): Architecture? {
            if (s.isNullOrBlank()) return null
            val n = s.uppercase().replace("-", "_").replace(" ", "_")
            entries.firstOrNull { it.name == n }?.let { return it }
            return when {
                "COLONIAL" in n || "GEORGIAN" in n || "FEDERAL" in n -> COLONIAL
                "RANCH" in n || "RAMBLER" in n -> RANCH
                "CRAFTSMAN" in n || "ARTS" in n -> CRAFTSMAN
                "CAPE" in n -> CAPE_COD
                "VICTORIAN" in n || "QUEEN" in n -> VICTORIAN
                "TUDOR" in n -> TUDOR
                "CONTEMP" in n -> CONTEMPORARY
                "MODERN" in n || "MID" in n -> MODERN
                "FARM" in n -> FARMHOUSE
                "SPANISH" in n || "MEDITER" in n || "MISSION" in n || "PUEBLO" in n || "STUCCO" in n -> MEDITERRANEAN
                "SPLIT" in n || "BI_LEVEL" in n -> SPLIT_LEVEL
                "TOWN" in n || "ROW" in n || "CONDO" in n -> TOWNHOUSE
                "APART" in n || "MULTI" in n || "DORM" in n || "RESIDENTIAL" in n -> APARTMENT
                "OFFICE" in n || "COMMERC" in n || "RETAIL" in n || "STORE" in n || "INDUSTR" in n || "WAREHOUSE" in n -> COMMERCIAL
                "CHURCH" in n || "SCHOOL" in n || "CIVIC" in n || "HOSPITAL" in n || "LIBRARY" in n || "GOVERN" in n -> CIVIC
                "COTTAGE" in n -> COTTAGE
                "BUNGALOW" in n -> BUNGALOW
                "A_FRAME" in n || "CHALET" in n -> A_FRAME
                else -> null
            }
        }
    }
}

enum class RoofType { GABLE, HIP, FLAT, CROSS_GABLE, GAMBREL, MANSARD }

enum class ColorFamily { WHITE, LIGHT, BEIGE, GRAY, DARK, RED, BLUE, GREEN, YELLOW }

@Serializable
data class LatLng(val lat: Double, val lng: Double)

/** Everything we learned about a property, merged from every source. */
/** What kind of structure this is; anything but HOUSE is modelled from its real footprint as a large building. */
enum class BuildingKind(val label: String) {
    HOUSE("Home"), MULTI_FAMILY("Apartments"), OFFICE("Office"), RETAIL("Retail"), CIVIC("Civic"), INDUSTRIAL("Industrial"), BUILDING("Building");

    companion object {
        /** From an OSM `building=*` value and/or a property-record type, plus size as a tie-breaker. */
        fun of(osmType: String?, recordType: String?, footprintSqft: Double, levels: Int?): BuildingKind {
            val r = recordType?.lowercase() ?: ""
            when {
                "apartment" in r || "multi" in r || "condo" in r && footprintSqft > 6000 -> return MULTI_FAMILY
                "commercial" in r || "office" in r -> return OFFICE
            }
            return when (osmType?.lowercase()) {
                "apartments", "dormitory", "residential", "flats" -> if (footprintSqft < 2500 && (levels ?: 0) <= 2) HOUSE else MULTI_FAMILY
                "office", "commercial" -> OFFICE
                "retail", "supermarket", "kiosk", "mall", "shop" -> RETAIL
                "church", "cathedral", "chapel", "mosque", "synagogue", "temple", "school", "university", "college", "hospital",
                "civic", "public", "government", "train_station", "fire_station", "library", "museum", "hotel" -> CIVIC
                "industrial", "warehouse", "factory", "manufacture", "hangar" -> INDUSTRIAL
                "house", "detached", "semidetached_house", "terrace", "bungalow", "cabin", "farm", "villa", "static_caravan", "houseboat" -> HOUSE
                else -> if (footprintSqft > 9000 || (levels ?: 0) >= 4) BUILDING else HOUSE // untyped: only a really big footprint isn't a home
            }
        }
    }
}

data class Outbuilding(val outline: List<Pair<Float, Float>>, val garage: Boolean, val doorToward: Pair<Float, Float>?)

data class FrontWing(val u0: Float, val u1: Float, val depthFt: Float)

/** An opening seen in a façade photo: u across the house (0..1 left→right from the street), v up the wall in eave heights (0 = ground, 1 = eave). */
data class SeenBox(val u0: Float, val u1: Float, val v0: Float, val v1: Float)

/** A bush seen in the photo: centre u, half-width as a fraction of the house width, height in eave heights. */
data class SeenShrub(val u: Float, val ru: Float, val hv: Float)

/** What a vision read of a real façade photo actually saw — the only source of windows, doors and shrubs on a real house. */
data class SeenFacade(
    val windows: List<SeenBox> = emptyList(),
    val doors: List<SeenBox> = emptyList(),
    val garageDoors: List<SeenBox> = emptyList(),
    val shrubs: List<SeenShrub> = emptyList(),
    /** Porch span across the façade (from its columns/beam), if one was seen. */
    val porch: Pair<Float, Float>? = null,
)

/** A mapped tree (OSM natural=tree) in the house's frame (feet), with its tagged size when known. */
data class MappedTree(val x: Float, val z: Float, val heightFt: Float, val crownFt: Float, val conifer: Boolean)

data class HouseProfile(
    val address: String,
    val location: LatLng?,
    val footprint: List<LatLng> = emptyList(),
    val frontWidthFt: Double = 45.0,
    val depthFt: Double = 32.0,
    val stories: Int = 1,
    val roofType: RoofType = RoofType.GABLE,
    /** Roof color only when mapped or supplied by a building data source. */
    val roofColor: Int? = null,
    val facadeMaterial: String? = null,
    val roofMaterial: String? = null,
    val roofPitch: Double = 6.0 / 12.0, // rise / run
    val architecture: Architecture = Architecture.RANCH,
    val bodyColor: Int = 0xFFD9D4C7.toInt(),
    val trimColor: Int = 0xFFFFFFFF.toInt(),
    val colorFamily: ColorFamily = ColorFamily.BEIGE,
    val hasGarage: Boolean = true,
    val hasPorch: Boolean = false,
    val squareFeet: Int? = null,
    val yearBuilt: Int? = null,
    /** Sections that project toward the street, measured from the real footprint (u = 0..1 left→right as seen from the street). */
    val frontWings: List<FrontWing> = emptyList(),
    /** Style came from a record or the photo (not a guess), so style-typical features may be modelled. */
    val styleKnown: Boolean = false,
    /** Illustrative demo house: may show landscaping and props no data source can confirm. */
    val showcase: Boolean = false,
    val kind: BuildingKind = BuildingKind.HOUSE,
    /** Compass bearing from the building toward its street (orients the real footprint in 3D). */
    val facingDeg: Double? = null,
    /** Attached garage door / front door centres across the façade (0..1, left→right from the street), from OSM driveways/entrances. */
    val garageU: Float? = null,
    val doorU: Float? = null,
    /** Mapped driveways and outbuildings in the house's frame (feet: x right, z toward the street, façade at z = depth/2). */
    val driveways: List<List<Pair<Float, Float>>> = emptyList(),
    val outbuildings: List<Outbuilding> = emptyList(),
    /** Windows/doors/shrubs a photo reading actually saw (null = no photo read). */
    val seen: SeenFacade? = null,
    val trees: List<MappedTree> = emptyList(),
    val sources: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
)

// ---------------------------------------------------------------- Façade geometry
// All coordinates are normalized to the façade image: x,y in 0..1 (y down).

@Serializable
data class P(val x: Float, val y: Float)

@Serializable
data class Rect(val l: Float, val t: Float, val r: Float, val b: Float) {
    val cx get() = (l + r) / 2f
    val cy get() = (t + b) / 2f
    val w get() = r - l
    val h get() = b - t
}

@Serializable
data class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float)

@Serializable
data class FacadeGeometry(
    /** Horizontal-ish gutter/eave runs (where icicles hang). */
    val eaves: List<List<P>> = emptyList(),
    /** Sloped gable edges / rakes. */
    val rakes: List<List<P>> = emptyList(),
    /** Roof ridges (top horizontal lines). */
    val ridges: List<List<P>> = emptyList(),
    /** Gable apex points (stars, wreaths). */
    val peaks: List<P> = emptyList(),
    val windows: List<Rect> = emptyList(),
    val doors: List<Rect> = emptyList(),
    val garageDoors: List<Rect> = emptyList(),
    /** Porch columns: bottom to top line. */
    val columns: List<List<P>> = emptyList(),
    /** Porch beam/ceiling line (swags, hanging ornaments). */
    val porchBeams: List<List<P>> = emptyList(),
    val shrubs: List<Ellipse> = emptyList(),
    /** Blank wall spots good for motifs. */
    val wallSpots: List<P> = emptyList(),
    /** Normalized x-span of the house body in the image (for scale). */
    val houseLeft: Float = 0.1f,
    val houseRight: Float = 0.9f,
    /** Image aspect (width / height) the geometry was authored against. */
    val aspect: Float = 4f / 3f,
    val source: String = "template",
)

// ---------------------------------------------------------------- Results

enum class FacadeSource(val label: String) { STREET_VIEW("Street View"), PHOTO("Your photo"), MODEL("3D-style model") }

data class BomLine(
    val item: DecorItem,
    val quantity: Int,
    val lengthFt: Double?,
    val cost: Double,
    val surface: String,
    /** Indexes of the look layers this line was bought for (what a swap replaces). Empty for added accessories. */
    val layers: List<Int> = emptyList(),
)

data class Estimate(
    val lines: List<BomLine>,
    val total: Double,
    val watts: Double,
    val rooflineFt: Double,
    val eaveFt: Double,
    val rakeFt: Double,
)
