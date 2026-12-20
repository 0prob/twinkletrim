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
    private class Cache(val catalog: DecorCatalog, val byId: Map<String, DecorItem>)
    @Volatile private var cached: Cache? = null

    private fun entry(): Cache = cached ?: synchronized(this) {
        cached ?: load().let { Cache(it, it.items.associateBy { item -> item.id }) }.also { cached = it }
    }

    fun catalog(): DecorCatalog = entry().catalog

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
        val byId = parsed.items.associateBy { it.id }
        require(parsed.looks.all { l -> l.layers.all { it.itemId in byId } }) { "Catalog look references unknown item" }
        val target = File(context.filesDir, "decor_catalog.json")
        val tmp = File(context.filesDir, "decor_catalog.json.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) { target.writeText(text); tmp.delete() }
        cached = Cache(parsed, byId)
        parsed
    }

    /**
     * Fetch the live catalog from the backend and install it when it is newer than the one in use.
     * Returns true when a newer catalog was installed (the caller re-ranks looks). Offline or no
     * backend configured: false, and the bundled/previously installed catalog stays.
     */
    suspend fun refresh(baseUrl: String): Boolean {
        if (baseUrl.isBlank()) return false
        val (code, body) = runCatching { Http.call(baseUrl.trimEnd('/') + "/v1/catalog", timeoutSec = 15) }.getOrNull() ?: return false
        if (code != 200) return false
        val remote = runCatching { json.decodeFromString(DecorCatalog.serializer(), body) }.getOrNull() ?: return false
        if (remote.version <= catalog().version) return false
        return installOverride(body).isSuccess
    }

    fun item(id: String): DecorItem? = entry().byId[id]

    fun itemsByCategory(category: String) = catalog().items.filter { it.category == category }
}
