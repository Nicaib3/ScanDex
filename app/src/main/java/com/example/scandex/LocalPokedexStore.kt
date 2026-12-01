package com.example.scandex

import android.content.Context
import android.util.JsonReader
import android.util.Log
import org.json.JSONObject
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Almacén local en memoria de los Pokémon cargados desde `assets/pokedex_gen*.json`.
 * - En Android lee con `JsonReader` (streaming, sin árbol `JSONObject`).
 * - Construye `PokemonFullInfo` (habilidades, evoluciones y movimientos) de forma perezosa
 *   por Pokémon consultado, para que el arranque sea casi instantáneo y con mínima RAM.
 * - Detecta automáticamente archivos adicionales (`pokedex_gen2.json`, etc.) en el futuro.
 */
object LocalPokedexStore {

    private const val TAG = "LocalPokedexStore"
    internal const val LOCAL_SPRITE_PREFIX = "local://pokemon/sprites/"
    internal const val LOCAL_ARTWORK_PREFIX = "local://pokemon/artworks/"
    internal const val LOCAL_MOVE_PREFIX = "local://move/"

    private class RawPokemonRecord(
        val id: Int,
        val name: String,
        val genus: String,
        val desc: String,
        val heightMeters: Double,
        val weightKg: Double,
        val types: List<String>,
        val hp: Int,
        val attack: Int,
        val defense: Int,
        val spAttack: Int,
        val spDefense: Int,
        val speed: Int,
        val abilityPairs: List<Pair<Int, Boolean>>,
        val evoIds: IntArray,
        val movePairs: IntArray // pares intercalados [level, moveId, level, moveId, ...]
    )

    private class CatalogData(
        val summaries: List<PokemonSummary>,
        val gen1Summaries: List<PokemonSummary>,
        val detailsById: Map<Int, PokemonDetail>,
        val teamMembersById: Map<Int, PokemonTeamMember>,
        val rawRecordsById: Map<Int, RawPokemonRecord>,
        val abilitiesById: Map<Int, Pair<String, String>>,
        val evoNames: Map<Int, String>,
        val movesById: Map<Int, PokemonMoveDetail>,
        val movesBySlug: Map<String, PokemonMoveDetail>
    ) {
        val fullInfoCache = ConcurrentHashMap<Int, PokemonFullInfo>()
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var catalog: CatalogData? = null

    private val lock = Any()

    val isLoaded: Boolean
        get() = catalog != null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun preloadSync() {
        ensureLoaded()
    }

    fun preloadAsync() {
        if (catalog != null || appContext == null) return
        Thread {
            runCatching { ensureLoaded() }
                .onFailure { Log.w(TAG, "Error en precarga de Pokédex local", it) }
        }.start()
    }

    fun containsPokemon(id: Int): Boolean =
        ensureLoaded()?.detailsById?.containsKey(id) == true

    fun getPokemonList(): List<PokemonSummary>? =
        ensureLoaded()?.summaries?.takeIf { it.isNotEmpty() }

    fun getGen1PokemonList(): List<PokemonSummary>? =
        ensureLoaded()?.gen1Summaries?.takeIf { it.isNotEmpty() }

    fun getPokemonDetail(id: Int): PokemonDetail? =
        ensureLoaded()?.detailsById?.get(id)

    fun getPokemonFullInfo(id: Int): PokemonFullInfo? {
        val data = ensureLoaded() ?: return null
        data.fullInfoCache[id]?.let { return it }
        val rec = data.rawRecordsById[id] ?: return null
        return buildFullInfo(rec, data).also { data.fullInfoCache.putIfAbsent(id, it) }
    }

    fun getTeamMember(id: Int): PokemonTeamMember? =
        ensureLoaded()?.teamMembersById?.get(id)

    fun getMoveDetail(moveKeyOrUrl: String): PokemonMoveDetail? {
        val data = ensureLoaded() ?: return null
        val trimmed = moveKeyOrUrl.trim().trimEnd('/')
        val lastSegment = trimmed.substringAfterLast('/')
        lastSegment.toIntOrNull()?.let { moveId ->
            data.movesById[moveId]?.let { return it }
        }
        return data.movesBySlug[lastSegment.lowercase(Locale.US)]
    }

    fun localSpriteRef(id: Int): String = "$LOCAL_SPRITE_PREFIX$id.webp"

    fun localArtworkRef(id: Int): String = "$LOCAL_ARTWORK_PREFIX$id.webp"

    fun localMoveRef(moveId: Int): String = "$LOCAL_MOVE_PREFIX$moveId"

    /** Carga un JSON directamente en memoria (útil para pruebas unitarias JVM). */
    internal fun loadFromJsonTexts(jsonTexts: List<String>) {
        synchronized(lock) {
            catalog = parseBundlesFromStrings(jsonTexts)
        }
    }

    internal fun clearForTests() {
        synchronized(lock) {
            catalog = null
            appContext = null
        }
    }

    private fun ensureLoaded(): CatalogData? {
        catalog?.let { return it }
        val ctx = appContext ?: return null
        synchronized(lock) {
            catalog?.let { return it }
            val assetFiles = runCatching {
                ctx.assets.list("")
                    .orEmpty()
                    .filter { it.startsWith("pokedex_gen") && it.endsWith(".json") }
                    .sorted()
            }.getOrDefault(emptyList())

            if (assetFiles.isEmpty()) return null

            val startMs = System.nanoTime()
            val rawAbilities = HashMap<Int, Pair<String, String>>(128)
            val movesById = HashMap<Int, PokemonMoveDetail>(512)
            val movesBySlug = HashMap<String, PokemonMoveDetail>(512)
            val evoNames = HashMap<Int, String>(200)
            val rawRecords = ArrayList<RawPokemonRecord>(200)

            for (fileName in assetFiles) {
                runCatching {
                    ctx.assets.open(fileName).use { stream ->
                        JsonReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                            parseStreamInto(
                                reader,
                                rawAbilities,
                                movesById,
                                movesBySlug,
                                evoNames,
                                rawRecords
                            )
                        }
                    }
                }.onFailure {
                    Log.w(TAG, "No se pudo leer $fileName desde assets", it)
                }
            }

            if (rawRecords.isEmpty()) return null

            val parsed = finalizeCatalog(rawAbilities, movesById, movesBySlug, evoNames, rawRecords)
            catalog = parsed
            val elapsedMs = (System.nanoTime() - startMs) / 1_000_000L
            Log.d(
                TAG,
                "Pokédex local lista en ${elapsedMs}ms: ${parsed.summaries.size} Pokémon, ${parsed.movesById.size} movimientos"
            )
            return parsed
        }
    }

    private fun buildFullInfo(rec: RawPokemonRecord, data: CatalogData): PokemonFullInfo {
        val abilities = ArrayList<PokemonAbilityInfo>(rec.abilityPairs.size)
        for ((abilityId, isHidden) in rec.abilityPairs) {
            val abInfo = data.abilitiesById[abilityId]
            abilities.add(
                PokemonAbilityInfo(
                    name = abInfo?.first?.ifBlank { "Habilidad #$abilityId" } ?: "Habilidad #$abilityId",
                    isHidden = isHidden,
                    description = abInfo?.second ?: "Sin descripción disponible."
                )
            )
        }

        val evolutions = ArrayList<PokemonEvolutionStage>(rec.evoIds.size)
        for (evoId in rec.evoIds) {
            evolutions.add(
                PokemonEvolutionStage(
                    id = evoId,
                    name = data.evoNames[evoId] ?: "#$evoId",
                    spriteUrl = localSpriteRef(evoId)
                )
            )
        }

        val moveCount = rec.movePairs.size / 2
        val moves = ArrayList<PokemonMoveSummary>(moveCount)
        var i = 0
        while (i + 1 < rec.movePairs.size) {
            val level = rec.movePairs[i]
            val moveId = rec.movePairs[i + 1]
            val moveDetail = data.movesById[moveId]
            moves.add(
                PokemonMoveSummary(
                    level = level,
                    displayName = moveDetail?.name?.ifBlank { "Movimiento #$moveId" } ?: "Movimiento #$moveId",
                    url = localMoveRef(moveId)
                )
            )
            i += 2
        }

        val (weaknesses, strengths, resistances) = PokemonTypeChart.calculateInteractions(rec.types)
        return PokemonFullInfo(
            id = rec.id,
            name = rec.name,
            genus = rec.genus,
            description = rec.desc,
            types = rec.types,
            heightMeters = rec.heightMeters,
            weightKg = rec.weightKg,
            spriteUrl = localArtworkRef(rec.id),
            abilities = abilities,
            hp = rec.hp,
            attack = rec.attack,
            defense = rec.defense,
            spAttack = rec.spAttack,
            spDefense = rec.spDefense,
            speed = rec.speed,
            evolutions = evolutions,
            weaknesses = weaknesses,
            strengths = strengths,
            resistances = resistances,
            moves = moves
        )
    }

    private fun parseStreamInto(
        reader: JsonReader,
        rawAbilities: MutableMap<Int, Pair<String, String>>,
        movesById: MutableMap<Int, PokemonMoveDetail>,
        movesBySlug: MutableMap<String, PokemonMoveDetail>,
        evoNames: MutableMap<Int, String>,
        rawRecords: MutableList<RawPokemonRecord>
    ) {
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "abilities" -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val id = reader.nextName().toIntOrNull()
                        if (id == null) {
                            reader.skipValue()
                            continue
                        }
                        var abName = ""
                        var abDesc = "Sin descripción disponible."
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "name" -> abName = reader.nextString()
                                "desc" -> abDesc = reader.nextString()
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                        rawAbilities[id] = abName to abDesc
                    }
                    reader.endObject()
                }
                "moves" -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val id = reader.nextName().toIntOrNull()
                        if (id == null) {
                            reader.skipValue()
                            continue
                        }
                        var rawSlug = ""
                        var mvName = ""
                        var mvType = "NORMAL"
                        var pwr = "—"
                        var acc = "—"
                        var pp = "—"
                        var cat = "—"
                        var eff = "Sin descripción disponible."
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "raw" -> rawSlug = reader.nextString()
                                "name" -> mvName = reader.nextString()
                                "type" -> mvType = reader.nextString().uppercase(Locale.US)
                                "pwr" -> pwr = reader.nextString()
                                "acc" -> acc = reader.nextString()
                                "pp" -> pp = reader.nextString()
                                "cat" -> cat = reader.nextString()
                                "eff" -> eff = reader.nextString()
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                        val detail = PokemonMoveDetail(mvName, mvType, pwr, acc, pp, cat, eff)
                        movesById[id] = detail
                        if (rawSlug.isNotBlank()) {
                            movesBySlug[rawSlug.lowercase(Locale.US)] = detail
                        }
                    }
                    reader.endObject()
                }
                "evoNames" -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val id = reader.nextName().toIntOrNull()
                        if (id != null) {
                            evoNames[id] = reader.nextString()
                        } else {
                            reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
                "pokemon" -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val keyId = reader.nextName().toIntOrNull() ?: 0
                        var id = keyId
                        var name = ""
                        var genus = ""
                        var desc = "Sin descripción de Pokédex disponible."
                        var h = 0.0
                        var w = 0.0
                        val types = ArrayList<String>(2)
                        var hp = 0
                        var atk = 0
                        var def = 0
                        var spAtk = 0
                        var spDef = 0
                        var spd = 0
                        val abilityPairs = ArrayList<Pair<Int, Boolean>>(3)
                        val evoList = ArrayList<Int>(3)
                        val moveList = ArrayList<Int>(48)

                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "id" -> id = reader.nextInt()
                                "name" -> name = reader.nextString()
                                "genus" -> genus = reader.nextString()
                                "desc" -> desc = reader.nextString()
                                "h" -> h = reader.nextDouble()
                                "w" -> w = reader.nextDouble()
                                "types" -> {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        types.add(reader.nextString().uppercase(Locale.US))
                                    }
                                    reader.endArray()
                                }
                                "stats" -> {
                                    reader.beginArray()
                                    var idx = 0
                                    while (reader.hasNext()) {
                                        val s = reader.nextInt()
                                        when (idx) {
                                            0 -> hp = s
                                            1 -> atk = s
                                            2 -> def = s
                                            3 -> spAtk = s
                                            4 -> spDef = s
                                            5 -> spd = s
                                        }
                                        idx++
                                    }
                                    reader.endArray()
                                }
                                "abilities" -> {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        reader.beginArray()
                                        val aid = reader.nextInt()
                                        val hidden = if (reader.hasNext()) reader.nextBoolean() else false
                                        while (reader.hasNext()) reader.skipValue()
                                        reader.endArray()
                                        abilityPairs.add(aid to hidden)
                                    }
                                    reader.endArray()
                                }
                                "evo" -> {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        evoList.add(reader.nextInt())
                                    }
                                    reader.endArray()
                                }
                                "moves" -> {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        reader.beginArray()
                                        val lvl = reader.nextInt()
                                        val mid = reader.nextInt()
                                        while (reader.hasNext()) reader.skipValue()
                                        reader.endArray()
                                        moveList.add(lvl)
                                        moveList.add(mid)
                                    }
                                    reader.endArray()
                                }
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()

                        if (id > 0) {
                            val finalName = name.ifBlank { "#$id" }
                            if (!evoNames.containsKey(id)) evoNames[id] = finalName
                            rawRecords.add(
                                RawPokemonRecord(
                                    id = id,
                                    name = finalName,
                                    genus = genus,
                                    desc = desc,
                                    heightMeters = h,
                                    weightKg = w,
                                    types = types,
                                    hp = hp,
                                    attack = atk,
                                    defense = def,
                                    spAttack = spAtk,
                                    spDefense = spDef,
                                    speed = spd,
                                    abilityPairs = abilityPairs,
                                    evoIds = evoList.toIntArray(),
                                    movePairs = moveList.toIntArray()
                                )
                            )
                        }
                    }
                    reader.endObject()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
    }

    private fun parseBundlesFromStrings(jsonTexts: List<String>): CatalogData {
        val rawAbilities = HashMap<Int, Pair<String, String>>(128)
        val movesById = HashMap<Int, PokemonMoveDetail>(512)
        val movesBySlug = HashMap<String, PokemonMoveDetail>(512)
        val evoNames = HashMap<Int, String>(200)
        val rawRecords = ArrayList<RawPokemonRecord>(200)

        for (text in jsonTexts) {
            val root = JSONObject(text)

            root.optJSONObject("abilities")?.let { abilitiesObj ->
                val keys = abilitiesObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = key.toIntOrNull() ?: continue
                    val ab = abilitiesObj.getJSONObject(key)
                    rawAbilities[id] = ab.optString("name", "") to
                        ab.optString("desc", "Sin descripción disponible.")
                }
            }

            root.optJSONObject("moves")?.let { movesObj ->
                val keys = movesObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = key.toIntOrNull() ?: continue
                    val mv = movesObj.getJSONObject(key)
                    val detail = PokemonMoveDetail(
                        name = mv.optString("name", ""),
                        type = mv.optString("type", "NORMAL").uppercase(Locale.US),
                        power = mv.optString("pwr", "—"),
                        accuracy = mv.optString("acc", "—"),
                        pp = mv.optString("pp", "—"),
                        damageClass = mv.optString("cat", "—"),
                        effect = mv.optString("eff", "Sin descripción disponible.")
                    )
                    movesById[id] = detail
                    val rawSlug = mv.optString("raw", "").lowercase(Locale.US)
                    if (rawSlug.isNotBlank()) {
                        movesBySlug[rawSlug] = detail
                    }
                }
            }

            root.optJSONObject("evoNames")?.let { evoObj ->
                val keys = evoObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = key.toIntOrNull() ?: continue
                    evoNames[id] = evoObj.getString(key)
                }
            }

            root.optJSONObject("pokemon")?.let { pokemonObj ->
                val keys = pokemonObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val pk = pokemonObj.getJSONObject(key)
                    val id = pk.optInt("id", key.toIntOrNull() ?: 0)
                    if (id <= 0) continue

                    val name = pk.getString("name")
                    if (!evoNames.containsKey(id)) evoNames[id] = name

                    val typesArr = pk.optJSONArray("types")
                    val types = ArrayList<String>(typesArr?.length() ?: 0)
                    if (typesArr != null) {
                        for (i in 0 until typesArr.length()) {
                            types.add(typesArr.getString(i).uppercase(Locale.US))
                        }
                    }

                    val statsArr = pk.optJSONArray("stats")
                    val abilitiesArr = pk.optJSONArray("abilities")
                    val abilityPairs = ArrayList<Pair<Int, Boolean>>(abilitiesArr?.length() ?: 0)
                    if (abilitiesArr != null) {
                        for (i in 0 until abilitiesArr.length()) {
                            val pair = abilitiesArr.getJSONArray(i)
                            abilityPairs.add(pair.getInt(0) to pair.optBoolean(1, false))
                        }
                    }

                    val evoArr = pk.optJSONArray("evo")
                    val evoIds = if (evoArr != null) {
                        IntArray(evoArr.length()) { i -> evoArr.getInt(i) }
                    } else IntArray(0)

                    val movesArr = pk.optJSONArray("moves")
                    val movePairs = if (movesArr != null) {
                        IntArray(movesArr.length() * 2).also { out ->
                            for (i in 0 until movesArr.length()) {
                                val pair = movesArr.getJSONArray(i)
                                out[i * 2] = pair.getInt(0)
                                out[i * 2 + 1] = pair.getInt(1)
                            }
                        }
                    } else IntArray(0)

                    rawRecords.add(
                        RawPokemonRecord(
                            id = id,
                            name = name,
                            genus = pk.optString("genus", ""),
                            desc = pk.optString("desc", "Sin descripción de Pokédex disponible."),
                            heightMeters = pk.optDouble("h", 0.0),
                            weightKg = pk.optDouble("w", 0.0),
                            types = types,
                            hp = statsArr?.optInt(0, 0) ?: 0,
                            attack = statsArr?.optInt(1, 0) ?: 0,
                            defense = statsArr?.optInt(2, 0) ?: 0,
                            spAttack = statsArr?.optInt(3, 0) ?: 0,
                            spDefense = statsArr?.optInt(4, 0) ?: 0,
                            speed = statsArr?.optInt(5, 0) ?: 0,
                            abilityPairs = abilityPairs,
                            evoIds = evoIds,
                            movePairs = movePairs
                        )
                    )
                }
            }
        }

        return finalizeCatalog(rawAbilities, movesById, movesBySlug, evoNames, rawRecords)
    }

    private fun finalizeCatalog(
        rawAbilities: Map<Int, Pair<String, String>>,
        movesById: Map<Int, PokemonMoveDetail>,
        movesBySlug: Map<String, PokemonMoveDetail>,
        evoNames: Map<Int, String>,
        rawRecords: List<RawPokemonRecord>
    ): CatalogData {
        val sorted = rawRecords.sortedBy { it.id }
        val summaries = ArrayList<PokemonSummary>(sorted.size)
        val gen1Summaries = ArrayList<PokemonSummary>(PokeApiService.GEN_1_COUNT)
        val detailsById = HashMap<Int, PokemonDetail>(sorted.size)
        val teamMembersById = HashMap<Int, PokemonTeamMember>(sorted.size)
        val rawRecordsById = HashMap<Int, RawPokemonRecord>(sorted.size)

        for (rec in sorted) {
            val id = rec.id
            val summary = PokemonSummary(id = id, name = rec.name)
            summaries.add(summary)
            if (id in 1..PokeApiService.GEN_1_COUNT) {
                gen1Summaries.add(summary)
            }
            val spriteRef = localSpriteRef(id)
            val artworkRef = localArtworkRef(id)

            detailsById[id] = PokemonDetail(
                id = id,
                name = rec.name,
                types = rec.types,
                heightMeters = rec.heightMeters,
                weightKg = rec.weightKg,
                spriteUrl = spriteRef
            )
            teamMembersById[id] = PokemonTeamMember(
                pokemonId = id,
                name = rec.name,
                spriteUrl = artworkRef,
                types = rec.types,
                hp = rec.hp,
                attack = rec.attack,
                defense = rec.defense,
                spAttack = rec.spAttack,
                spDefense = rec.spDefense,
                speed = rec.speed
            )
            rawRecordsById[id] = rec
        }

        return CatalogData(
            summaries = summaries,
            gen1Summaries = gen1Summaries,
            detailsById = detailsById,
            teamMembersById = teamMembersById,
            rawRecordsById = rawRecordsById,
            abilitiesById = rawAbilities,
            evoNames = evoNames,
            movesById = movesById,
            movesBySlug = movesBySlug
        )
    }
}
