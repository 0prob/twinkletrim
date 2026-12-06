package com.twinkletrim.app.data

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The decor "database": a versioned, curated JSON catalog of items and complete looks.
 * A read-only, hand-curated dataset of ~40 items fits best as a bundled asset (instant, offline,
 * no migrations). An updated catalog can be dropped in without an app release: the newest of
 * [the bundled asset, filesDir/decor_catalog.json] wins (see [installOverride]).
 */
class CatalogRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var cached: DecorCatalog? = null

    fun catalog(): DecorCatalog = cached ?: synchronized(this) {
        cached ?: load().also { cached = it }
    }

    private fun load(): DecorCatalog {
        val bundled = context.assets.open("decor_catalog.json").bufferedReader().use { it.readText() }
            .let { json.decodeFromString(DecorCatalog.serializer(), it) }
        val override = File(context.filesDir, "decor_catalog.json")
        if (override.exists()) {
            runCatching { json.decodeFromString(DecorCatalog.serializer(), override.readText()) }
                .getOrNull()?.let { if (it.version >= bundled.version) return it }
        }
        return bundled
    }

    /** Install a newer catalog (e.g. downloaded from a CMS). Validates before saving. */
    fun installOverride(text: String): Result<DecorCatalog> = runCatching {
        val parsed = json.decodeFromString(DecorCatalog.serializer(), text)
        require(parsed.items.isNotEmpty() && parsed.looks.isNotEmpty())
        File(context.filesDir, "decor_catalog.json").writeText(text)
        cached = parsed
        parsed
    }

    fun item(id: String): DecorItem? = catalog().items.firstOrNull { it.id == id }

    fun itemsByCategory(category: String) = catalog().items.filter { it.category == category }
}
