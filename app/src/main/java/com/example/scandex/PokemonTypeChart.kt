package com.example.scandex

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Matriz local de efectividad de los 18 tipos Pokémon.
 * Lee `assets/type_chart.json` cuando hay Context disponible y mantiene un respaldo embebido
 * para funcionar sin red ni Context (incluyendo tests unitarios JVM).
 */
internal object PokemonTypeChart {

    private const val TAG = "PokemonTypeChart"
    private const val ASSET_FILE = "type_chart.json"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var loadedChart: Map<String, TypeDamageRelations>? = null

    private val lock = Any()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun preload() {
        getChart()
    }

    fun relationsFor(type: String): TypeDamageRelations? =
        getChart()[type.trim().uppercase(Locale.US)]

    fun calculateInteractions(types: List<String>): Triple<List<String>, List<String>, List<String>> {
        val chart = getChart()
        val defenseMap = mutableMapOf<String, Double>()
        val strengthSet = mutableSetOf<String>()

        for (rawType in types) {
            val rel = chart[rawType.trim().uppercase(Locale.US)] ?: continue
            rel.doubleFrom.forEach { defenseMap[it] = (defenseMap[it] ?: 1.0) * 2.0 }
            rel.halfFrom.forEach { defenseMap[it] = (defenseMap[it] ?: 1.0) * 0.5 }
            rel.noFrom.forEach { defenseMap[it] = 0.0 }
            strengthSet.addAll(rel.doubleTo)
        }

        val weaknesses = defenseMap.filter { it.value > 1.0 }
            .entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .map { it.key }
        val resistances = defenseMap.filter { it.value < 1.0 }
            .entries.sortedWith(compareBy<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .map { it.key }
        return Triple(weaknesses, strengthSet.sorted(), resistances)
    }

    internal fun parseChartJson(jsonText: String): Map<String, TypeDamageRelations> {
        val root = JSONObject(jsonText)
        val result = HashMap<String, TypeDamageRelations>(18)
        val keys = root.keys()
        while (keys.hasNext()) {
            val typeName = keys.next().uppercase(Locale.US)
            val obj = root.getJSONObject(typeName)
            result[typeName] = TypeDamageRelations(
                doubleFrom = jsonArrayToSet(obj.optJSONArray("double_from")),
                halfFrom = jsonArrayToSet(obj.optJSONArray("half_from")),
                noFrom = jsonArrayToSet(obj.optJSONArray("no_from")),
                doubleTo = jsonArrayToSet(obj.optJSONArray("double_to"))
            )
        }
        return result
    }

    private fun getChart(): Map<String, TypeDamageRelations> {
        loadedChart?.let { return it }
        synchronized(lock) {
            loadedChart?.let { return it }
            val parsed = appContext?.let { ctx ->
                runCatching {
                    ctx.assets.open(ASSET_FILE).bufferedReader().use { it.readText() }
                }.mapCatching(::parseChartJson)
                    .onFailure { Log.w(TAG, "No se pudo leer $ASSET_FILE; usando tabla embebida", it) }
                    .getOrNull()
            }
            return (parsed?.takeIf { it.isNotEmpty() } ?: FALLBACK_CHART).also { loadedChart = it }
        }
    }

    private fun jsonArrayToSet(arr: JSONArray?): Set<String> {
        if (arr == null) return emptySet()
        val set = HashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            set.add(arr.getString(i).uppercase(Locale.US))
        }
        return set
    }

    private val FALLBACK_CHART: Map<String, TypeDamageRelations> = mapOf(
        "NORMAL" to TypeDamageRelations(
            doubleFrom = setOf("FIGHTING"),
            halfFrom = emptySet(),
            noFrom = setOf("GHOST"),
            doubleTo = emptySet()
        ),
        "FIGHTING" to TypeDamageRelations(
            doubleFrom = setOf("FAIRY", "FLYING", "PSYCHIC"),
            halfFrom = setOf("BUG", "DARK", "ROCK"),
            noFrom = emptySet(),
            doubleTo = setOf("DARK", "ICE", "NORMAL", "ROCK", "STEEL")
        ),
        "FLYING" to TypeDamageRelations(
            doubleFrom = setOf("ELECTRIC", "ICE", "ROCK"),
            halfFrom = setOf("BUG", "FIGHTING", "GRASS"),
            noFrom = setOf("GROUND"),
            doubleTo = setOf("BUG", "FIGHTING", "GRASS")
        ),
        "POISON" to TypeDamageRelations(
            doubleFrom = setOf("GROUND", "PSYCHIC"),
            halfFrom = setOf("BUG", "FAIRY", "FIGHTING", "GRASS", "POISON"),
            noFrom = emptySet(),
            doubleTo = setOf("FAIRY", "GRASS")
        ),
        "GROUND" to TypeDamageRelations(
            doubleFrom = setOf("GRASS", "ICE", "WATER"),
            halfFrom = setOf("POISON", "ROCK"),
            noFrom = setOf("ELECTRIC"),
            doubleTo = setOf("ELECTRIC", "FIRE", "POISON", "ROCK", "STEEL")
        ),
        "ROCK" to TypeDamageRelations(
            doubleFrom = setOf("FIGHTING", "GRASS", "GROUND", "STEEL", "WATER"),
            halfFrom = setOf("FIRE", "FLYING", "NORMAL", "POISON"),
            noFrom = emptySet(),
            doubleTo = setOf("BUG", "FIRE", "FLYING", "ICE")
        ),
        "BUG" to TypeDamageRelations(
            doubleFrom = setOf("FIRE", "FLYING", "ROCK"),
            halfFrom = setOf("FIGHTING", "GRASS", "GROUND"),
            noFrom = emptySet(),
            doubleTo = setOf("DARK", "GRASS", "PSYCHIC")
        ),
        "GHOST" to TypeDamageRelations(
            doubleFrom = setOf("DARK", "GHOST"),
            halfFrom = setOf("BUG", "POISON"),
            noFrom = setOf("FIGHTING", "NORMAL"),
            doubleTo = setOf("GHOST", "PSYCHIC")
        ),
        "STEEL" to TypeDamageRelations(
            doubleFrom = setOf("FIGHTING", "FIRE", "GROUND"),
            halfFrom = setOf("BUG", "DRAGON", "FAIRY", "FLYING", "GRASS", "ICE", "NORMAL", "PSYCHIC", "ROCK", "STEEL"),
            noFrom = setOf("POISON"),
            doubleTo = setOf("FAIRY", "ICE", "ROCK")
        ),
        "FIRE" to TypeDamageRelations(
            doubleFrom = setOf("GROUND", "ROCK", "WATER"),
            halfFrom = setOf("BUG", "FAIRY", "FIRE", "GRASS", "ICE", "STEEL"),
            noFrom = emptySet(),
            doubleTo = setOf("BUG", "GRASS", "ICE", "STEEL")
        ),
        "WATER" to TypeDamageRelations(
            doubleFrom = setOf("ELECTRIC", "GRASS"),
            halfFrom = setOf("FIRE", "ICE", "STEEL", "WATER"),
            noFrom = emptySet(),
            doubleTo = setOf("FIRE", "GROUND", "ROCK")
        ),
        "GRASS" to TypeDamageRelations(
            doubleFrom = setOf("BUG", "FIRE", "FLYING", "ICE", "POISON"),
            halfFrom = setOf("ELECTRIC", "GRASS", "GROUND", "WATER"),
            noFrom = emptySet(),
            doubleTo = setOf("GROUND", "ROCK", "WATER")
        ),
        "ELECTRIC" to TypeDamageRelations(
            doubleFrom = setOf("GROUND"),
            halfFrom = setOf("ELECTRIC", "FLYING", "STEEL"),
            noFrom = emptySet(),
            doubleTo = setOf("FLYING", "WATER")
        ),
        "PSYCHIC" to TypeDamageRelations(
            doubleFrom = setOf("BUG", "DARK", "GHOST"),
            halfFrom = setOf("FIGHTING", "PSYCHIC"),
            noFrom = emptySet(),
            doubleTo = setOf("FIGHTING", "POISON")
        ),
        "ICE" to TypeDamageRelations(
            doubleFrom = setOf("FIGHTING", "FIRE", "ROCK", "STEEL"),
            halfFrom = setOf("ICE"),
            noFrom = emptySet(),
            doubleTo = setOf("DRAGON", "FLYING", "GRASS", "GROUND")
        ),
        "DRAGON" to TypeDamageRelations(
            doubleFrom = setOf("DRAGON", "FAIRY", "ICE"),
            halfFrom = setOf("ELECTRIC", "FIRE", "GRASS", "WATER"),
            noFrom = emptySet(),
            doubleTo = setOf("DRAGON")
        ),
        "DARK" to TypeDamageRelations(
            doubleFrom = setOf("BUG", "FAIRY", "FIGHTING"),
            halfFrom = setOf("DARK", "GHOST"),
            noFrom = setOf("PSYCHIC"),
            doubleTo = setOf("GHOST", "PSYCHIC")
        ),
        "FAIRY" to TypeDamageRelations(
            doubleFrom = setOf("POISON", "STEEL"),
            halfFrom = setOf("BUG", "DARK", "FIGHTING"),
            noFrom = setOf("DRAGON"),
            doubleTo = setOf("DARK", "DRAGON", "FIGHTING")
        )
    )
}
