package com.example.scandex

import android.content.Context
import android.graphics.Bitmap
import android.util.JsonReader
import android.util.Log
import org.json.JSONArray
import java.io.InputStreamReader
import java.util.Locale

enum class OtherEntryType(val label: String) {
    ITEM("OBJETO"),
    ABILITY("HABILIDAD")
}

data class OtherEntrySummary(
    val id: Int,
    val rawName: String,
    val displayName: String,
    val type: OtherEntryType,
    val url: String,
    val spriteUrl: String?
)

data class OtherEntryDetail(
    val displayName: String,
    val localizedName: String,
    val type: OtherEntryType,
    val subtitle: String,
    val description: String,
    val spriteUrl: String?
)

/**
 * Catálogo local de objetos y habilidades leído desde `assets/others_local.json` (100% offline).
 * Usa `android.util.JsonReader` en streaming en Android para parsear las 2,537 entradas sin crear
 * miles de `JSONObject` intermedios en memoria.
 */
internal object OthersApiHelper {

    private const val TAG = "OthersApiHelper"
    private const val ASSET_FILE = "others_local.json"

    private data class OthersCatalog(
        val entries: List<OtherEntrySummary>,
        val detailsByKey: Map<String, OtherEntryDetail>
    )

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var catalog: OthersCatalog? = null

    private val lock = Any()

    val isLoaded: Boolean
        get() = catalog != null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun preloadSync() {
        ensureLoaded()
    }

    fun fetchAllEntries(): List<OtherEntrySummary> =
        ensureLoaded()?.entries
            ?: throw IllegalStateException("Catálogo local de objetos y habilidades no disponible")

    fun filterEntries(
        entries: List<OtherEntrySummary>,
        filterType: OtherEntryType?,
        query: String
    ): List<OtherEntrySummary> {
        val cleanQuery = query.trim()
        val details = catalog?.detailsByKey
        return entries.filter { entry ->
            val matchesType = filterType == null || entry.type == filterType
            if (!matchesType) return@filter false
            if (cleanQuery.isEmpty()) return@filter true

            val cachedName = details?.get(entry.url)?.localizedName
            entry.displayName.contains(cleanQuery, ignoreCase = true) ||
                entry.rawName.contains(cleanQuery, ignoreCase = true) ||
                (cachedName != null && cachedName.contains(cleanQuery, ignoreCase = true))
        }
    }

    fun fetchEntryDetail(entry: OtherEntrySummary): OtherEntryDetail =
        ensureLoaded()?.detailsByKey?.get(entry.url)
            ?: OtherEntryDetail(
                displayName = entry.displayName,
                localizedName = entry.displayName,
                type = entry.type,
                subtitle = "",
                description = "Sin descripción disponible.",
                spriteUrl = entry.spriteUrl
            )

    fun getCachedDetail(url: String): OtherEntryDetail? =
        catalog?.detailsByKey?.get(url)

    fun downloadSprite(imageUrl: String): Bitmap? =
        PokemonImageCache.loadBitmap(imageUrl, maxSizePx = 96)

    internal fun formatSlug(raw: String): String =
        raw.split('-')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            }

    internal fun loadFromJsonText(jsonText: String) {
        synchronized(lock) {
            catalog = parseLocalJson(jsonText)
        }
    }

    internal fun clearForTests() {
        synchronized(lock) {
            catalog = null
            appContext = null
        }
    }

    private fun ensureLoaded(): OthersCatalog? {
        catalog?.let { return it }
        val ctx = appContext ?: return null
        synchronized(lock) {
            catalog?.let { return it }
            return runCatching {
                ctx.assets.open(ASSET_FILE).use { stream ->
                    JsonReader(InputStreamReader(stream, Charsets.UTF_8)).use(::parseStreamingJson)
                }
            }.onFailure {
                Log.w(TAG, "No se pudo leer $ASSET_FILE desde assets", it)
            }.getOrNull()?.also { catalog = it }
        }
    }

    private fun parseStreamingJson(reader: JsonReader): OthersCatalog {
        val entries = ArrayList<OtherEntrySummary>(2600)
        val details = HashMap<String, OtherEntryDetail>(2600)

        reader.beginArray()
        while (reader.hasNext()) {
            var id = 0
            var rawName = ""
            var displayName = ""
            var localizedName = ""
            var typeStr = "ITEM"
            var subtitle = ""
            var description = "Sin descripción disponible."
            var hasSprite = false

            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "id" -> id = reader.nextInt()
                    "raw" -> rawName = reader.nextString()
                    "display" -> displayName = reader.nextString()
                    "name" -> localizedName = reader.nextString()
                    "type" -> typeStr = reader.nextString()
                    "subtitle" -> subtitle = reader.nextString()
                    "desc" -> description = reader.nextString()
                    "sp" -> hasSprite = reader.nextBoolean()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()

            val finalDisplay = displayName.ifBlank { formatSlug(rawName) }
            val finalLocalized = localizedName.ifBlank { finalDisplay }
            val type = if (typeStr == "ABILITY") OtherEntryType.ABILITY else OtherEntryType.ITEM
            val spriteRef = if (type == OtherEntryType.ITEM && hasSprite) {
                "${PokemonImageCache.LOCAL_ITEM_PREFIX}$rawName.webp"
            } else {
                null
            }
            val key = "local://others/${type.name.lowercase(Locale.US)}/$id"

            entries.add(
                OtherEntrySummary(
                    id = id,
                    rawName = rawName,
                    displayName = finalDisplay,
                    type = type,
                    url = key,
                    spriteUrl = spriteRef
                )
            )
            details[key] = OtherEntryDetail(
                displayName = finalDisplay,
                localizedName = finalLocalized,
                type = type,
                subtitle = subtitle,
                description = description,
                spriteUrl = spriteRef
            )
        }
        reader.endArray()
        return OthersCatalog(entries = entries, detailsByKey = details)
    }

    private fun parseLocalJson(jsonText: String): OthersCatalog {
        val arr = JSONArray(jsonText)
        val entries = ArrayList<OtherEntrySummary>(arr.length())
        val details = HashMap<String, OtherEntryDetail>(arr.length())

        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val id = obj.getInt("id")
            val rawName = obj.getString("raw")
            val displayName = obj.optString("display", formatSlug(rawName))
            val localizedName = obj.optString("name", displayName)
            val type = if (obj.optString("type") == "ABILITY") OtherEntryType.ABILITY else OtherEntryType.ITEM
            val subtitle = obj.optString("subtitle", "")
            val description = obj.optString("desc", "Sin descripción disponible.")
            val hasSprite = type == OtherEntryType.ITEM && obj.optBoolean("sp", false)
            val spriteRef = if (hasSprite) "${PokemonImageCache.LOCAL_ITEM_PREFIX}$rawName.webp" else null
            val key = "local://others/${type.name.lowercase(Locale.US)}/$id"

            entries.add(
                OtherEntrySummary(
                    id = id,
                    rawName = rawName,
                    displayName = displayName,
                    type = type,
                    url = key,
                    spriteUrl = spriteRef
                )
            )
            details[key] = OtherEntryDetail(
                displayName = displayName,
                localizedName = localizedName,
                type = type,
                subtitle = subtitle,
                description = description,
                spriteUrl = spriteRef
            )
        }
        return OthersCatalog(entries = entries, detailsByKey = details)
    }
}
