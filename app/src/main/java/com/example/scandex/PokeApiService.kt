package com.example.scandex

import android.graphics.Bitmap

data class PokemonSummary(
    val id: Int,
    val name: String
)

data class PokemonDetail(
    val id: Int,
    val name: String,
    val types: List<String>,
    val heightMeters: Double,
    val weightKg: Double,
    val spriteUrl: String?
)

data class PokemonAbilityInfo(
    val name: String,
    val isHidden: Boolean,
    val description: String
)

data class PokemonEvolutionStage(
    val id: Int,
    val name: String,
    val spriteUrl: String?
)

data class PokemonMoveSummary(
    val level: Int,
    val displayName: String,
    val url: String
)

data class PokemonMoveDetail(
    val name: String,
    val type: String,
    val power: String,
    val accuracy: String,
    val pp: String,
    val damageClass: String,
    val effect: String
)

data class PokemonFullInfo(
    val id: Int,
    val name: String,
    val genus: String,
    val description: String,
    val types: List<String>,
    val heightMeters: Double,
    val weightKg: Double,
    val spriteUrl: String?,
    val abilities: List<PokemonAbilityInfo>,
    val hp: Int,
    val attack: Int,
    val defense: Int,
    val spAttack: Int,
    val spDefense: Int,
    val speed: Int,
    val evolutions: List<PokemonEvolutionStage>,
    val weaknesses: List<String>,
    val strengths: List<String>,
    val resistances: List<String>,
    val moves: List<PokemonMoveSummary>
)

/** Todo lo necesario para pintar la ficha de un Pokémon: datos + imágenes ya decodificadas. */
data class PokemonFichaCompleta(
    val info: PokemonFullInfo,
    val sprite: Bitmap?,
    val evoSprites: List<Bitmap?>
)

/**
 * Fachada local de consultas de Pokémon respaldada al 100% por los JSON en `assets/`
 * ([LocalPokedexStore]) y las imágenes WebP descomprimidas bajo demanda ([PokemonImageCache]).
 */
object PokeApiService {

    const val GEN_1_COUNT = 151
    private const val MAX_FICHA_CACHE_SIZE = 4
    private const val ARTWORK_MAX_PX = 384
    private const val EVO_SPRITE_MAX_PX = 128

    // Caché LRU acotado de las últimas fichas completas armadas (JDK puro, seguro en JVM tests)
    private val fichaCacheLock = Any()
    private val fichaCache = object : LinkedHashMap<Int, PokemonFichaCompleta>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PokemonFichaCompleta>?): Boolean =
            size > MAX_FICHA_CACHE_SIZE
    }

    /** Libera las fichas cacheadas (p. ej. ante eventos de poca memoria). */
    fun clearFichaCache() {
        synchronized(fichaCacheLock) { fichaCache.clear() }
    }

    /** Devuelve la ficha si ya fue armada en memoria, o null si aún no está lista. */
    fun fichaEnCache(id: Int): PokemonFichaCompleta? =
        synchronized(fichaCacheLock) { fichaCache[id] }

    fun obtenerFichaCompleta(id: Int): PokemonFichaCompleta {
        fichaEnCache(id)?.let { return it }
        val info = fetchPokemonFullInfo(id)
        val sprite = info.spriteUrl?.let { downloadBitmap(it, ARTWORK_MAX_PX) }
        val evoSprites = info.evolutions.map { stage ->
            stage.spriteUrl?.let { downloadBitmap(it, EVO_SPRITE_MAX_PX) }
        }
        return PokemonFichaCompleta(info, sprite, evoSprites).also { ficha ->
            synchronized(fichaCacheLock) { fichaCache[id] = ficha }
        }
    }

    fun fetchGen1PokemonList(): List<PokemonSummary> =
        LocalPokedexStore.getGen1PokemonList()
            ?: throw IllegalStateException("Catálogo local de Pokédex no disponible")

    fun fetchPokemonDetail(id: Int): PokemonDetail =
        LocalPokedexStore.getPokemonDetail(id)
            ?: throw IllegalStateException("Pokémon #$id no disponible en la Pokédex local")

    fun fetchPokemonFullInfo(id: Int): PokemonFullInfo =
        LocalPokedexStore.getPokemonFullInfo(id)
            ?: throw IllegalStateException("Ficha local de Pokémon #$id no disponible")

    fun fetchMoveDetail(moveUrl: String): PokemonMoveDetail =
        LocalPokedexStore.getMoveDetail(moveUrl)
            ?: throw IllegalStateException("Movimiento local '$moveUrl' no disponible")

    fun downloadBitmap(imageUrl: String, maxSizePx: Int = 0): Bitmap? =
        PokemonImageCache.loadBitmap(imageUrl, maxSizePx)
}
