package com.example.scandex

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import java.io.FileNotFoundException

/**
 * Caché centralizado de imágenes locales optimizado para RAM (100% offline):
 * - Las imágenes permanecen comprimidas en WebP dentro de `assets/` y solo se decodifican
 *   a `Bitmap` al momento de mostrarse, escaladas con `inSampleSize` al tamaño necesario.
 * - Abre cada asset de APK una sola vez por decodificación.
 * - Mantiene un único `LruCache` acotado en RAM y libera memoria automáticamente ante
 *   eventos `onTrimMemory` / `onLowMemory` del sistema.
 */
object PokemonImageCache {

    private const val TAG = "PokemonImageCache"
    private const val MIN_CACHE_KB = 8 * 1024  // 8 MB
    private const val MAX_CACHE_KB = 24 * 1024 // 24 MB
    internal const val LOCAL_ITEM_PREFIX = "local://items/"

    private val ARTWORK_LEGACY_REGEX =
        Regex("""/sprites/pokemon/other/official-artwork/(\d+)\.(png|webp)$""", RegexOption.IGNORE_CASE)
    private val SPRITE_LEGACY_REGEX =
        Regex("""/sprites/pokemon/(\d+)\.(png|webp)$""", RegexOption.IGNORE_CASE)
    private val ITEM_LEGACY_REGEX =
        Regex("""/sprites/items/([^/]+)\.(png|webp)$""", RegexOption.IGNORE_CASE)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var memoryCacheInitialized = false

    private val memoryCache: LruCache<String, Bitmap> by lazy {
        memoryCacheInitialized = true
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheSizeKb = (maxKb / 10).coerceIn(MIN_CACHE_KB, MAX_CACHE_KB)
        object : LruCache<String, Bitmap>(cacheSizeKb) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun getFromMemory(imageUrl: String, maxSizePx: Int = 0): Bitmap? {
        if (imageUrl.isBlank() || !memoryCacheInitialized) return null
        val assetPath = resolveLocalAssetPath(imageUrl) ?: return null
        return memoryCache.get(buildCacheKey(assetPath, maxSizePx))
    }

    fun loadBitmap(imageUrl: String, maxSizePx: Int = 0): Bitmap? {
        if (imageUrl.isBlank()) return null

        val localAssetPath = resolveLocalAssetPath(imageUrl) ?: return null
        val cacheKey = buildCacheKey(localAssetPath, maxSizePx)

        memoryCache.get(cacheKey)?.let { return it }

        return decodeFromAssets(localAssetPath, maxSizePx)?.also { bmp ->
            memoryCache.put(cacheKey, bmp)
        }
    }

    /** Libera memoria de Bitmaps en RAM cuando Android lo solicita o la app pasa a segundo plano. */
    fun trimMemory(level: Int) {
        if (!memoryCacheInitialized) return
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> memoryCache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ->
                memoryCache.trimToSize(memoryCache.maxSize() / 2)
        }
    }

    fun clearMemory() {
        if (!memoryCacheInitialized) return
        memoryCache.evictAll()
    }

    internal fun calculateInSampleSize(rawWidth: Int, rawHeight: Int, maxSizePx: Int): Int {
        if (maxSizePx <= 0 || rawWidth <= 0 || rawHeight <= 0) return 1
        var inSampleSize = 1
        val maxDim = maxOf(rawWidth, rawHeight)
        while (maxDim / (inSampleSize * 2) >= maxSizePx) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun buildCacheKey(baseKey: String, maxSizePx: Int): String =
        if (maxSizePx > 0) "$baseKey@${maxSizePx}px" else baseKey

    internal fun resolveLocalAssetPath(imageUrl: String): String? {
        if (imageUrl.startsWith(LocalPokedexStore.LOCAL_SPRITE_PREFIX)) {
            return "pokemon/sprites/${imageUrl.removePrefix(LocalPokedexStore.LOCAL_SPRITE_PREFIX)}"
        }
        if (imageUrl.startsWith(LocalPokedexStore.LOCAL_ARTWORK_PREFIX)) {
            return "pokemon/artworks/${imageUrl.removePrefix(LocalPokedexStore.LOCAL_ARTWORK_PREFIX)}"
        }
        if (imageUrl.startsWith(LOCAL_ITEM_PREFIX)) {
            return "items/${imageUrl.removePrefix(LOCAL_ITEM_PREFIX)}"
        }
        // Compatibilidad con URLs antiguas guardadas previamente en equipos locales (PokemonTeamStore)
        ARTWORK_LEGACY_REGEX.find(imageUrl)?.groupValues?.getOrNull(1)?.let { id ->
            return "pokemon/artworks/$id.webp"
        }
        SPRITE_LEGACY_REGEX.find(imageUrl)?.groupValues?.getOrNull(1)?.let { id ->
            return "pokemon/sprites/$id.webp"
        }
        ITEM_LEGACY_REGEX.find(imageUrl)?.groupValues?.getOrNull(1)?.let { itemSlug ->
            return "items/$itemSlug.webp"
        }
        return null
    }

    private fun decodeFromAssets(assetPath: String, maxSizePx: Int): Bitmap? {
        val ctx = appContext ?: return null
        return try {
            if (maxSizePx <= 0) {
                ctx.assets.open(assetPath).use { BitmapFactory.decodeStream(it) }
            } else {
                // Lee los bytes comprimidos una sola vez para evitar doble apertura en AssetManager
                val bytes = ctx.assets.open(assetPath).use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxSizePx)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            }
        } catch (_: FileNotFoundException) {
            null
        } catch (e: Exception) {
            Log.w(TAG, "Error decodificando asset local $assetPath", e)
            null
        }
    }
}
