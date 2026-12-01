package com.example.scandex

import android.app.Application

/**
 * Inicializa y precarga en RAM el catálogo JSON local, la tabla de tipos, los almacenes
 * cifrados y el caché de imágenes WebP al arrancar la aplicación, y libera Bitmaps cuando
 * Android solicita RAM.
 */
class ScanDexApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PokemonTypeChart.init(this)
        LocalPokedexStore.init(this)
        OthersApiHelper.init(this)
        PokemonImageCache.init(this)

        // Prioridad normal: Pokédex Gen 1 + stores pequeños para que Biblioteca/Favoritos/Equipos abran al instante
        Thread {
            runCatching {
                PokemonTypeChart.preload()
                LocalPokedexStore.preloadSync()
                PokemonEncounterStore.preload(this)
                PokemonFavoriteStore.preload(this)
                PokemonTeamStore.preload(this)
            }
        }.apply {
            name = "ScanDex-PreloadCore"
            start()
        }

        // Prioridad normal: catálogo de objetos/habilidades (streaming JsonReader es rápido y evita inversión de prioridad)
        Thread {
            runCatching {
                OthersApiHelper.preloadSync()
            }
        }.apply {
            name = "ScanDex-PreloadOthers"
            start()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        PokemonImageCache.trimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            PokeApiService.clearFichaCache()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        PokemonImageCache.clearMemory()
        PokeApiService.clearFichaCache()
    }
}
