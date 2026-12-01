package com.example.scandex

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Pantalla de Pokémon favoritos respaldada por `RecyclerView` + `LocalPokedexStore` + `PokemonImageCache`.
 */
class Favorites : AppCompatActivity() {

    private lateinit var rvFavorites: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvEmpty: TextView
    private lateinit var btnFilterTypes: TextView
    private lateinit var etSearch: EditText

    private val executor: ExecutorService = Executors.newFixedThreadPool(4)
    private val detailsById = ConcurrentHashMap<Int, PokemonDetail>()

    private var favoriteIds: List<Int> = emptyList()
    private var unlockedIds: Set<Int> = emptySet()
    private var selectedType: String? = null
    private var currentQuery: String = ""
    private var skipNextResume = true
    private var loadGeneration = 0
    private var spriteTargetPx: Int = 96

    private lateinit var adapter: FavoritesAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_favorites)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        rvFavorites = findViewById(R.id.rvFavorites)
        progressBar = findViewById(R.id.progressBarFavorites)
        tvEmpty = findViewById(R.id.tvEmptyFavorites)
        btnFilterTypes = findViewById(R.id.favTypes)
        etSearch = findViewById(R.id.etFavSearch)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        spriteTargetPx = dp(SPRITE_TARGET_DP)

        adapter = FavoritesAdapter()
        rvFavorites.layoutManager = LinearLayoutManager(this)
        rvFavorites.setHasFixedSize(true)
        rvFavorites.setItemViewCacheSize(10)
        rvFavorites.adapter = adapter

        configurarFiltroTipos()
        configurarBusqueda()
        loadFavoritesFromLocalStorage()
    }

    override fun onResume() {
        super.onResume()
        if (skipNextResume) {
            skipNextResume = false
            return
        }
        if (LocalPokedexStore.isLoaded && PokemonEncounterStore.isLoaded && PokemonFavoriteStore.isLoaded) {
            val currentFavs = PokemonFavoriteStore.getFavoriteIds(this).toList()
            val currentUnlocked = PokemonEncounterStore.getEncounteredIds(this)
            preloadLocalDetails(currentFavs)
            unlockedIds = currentUnlocked
            favoriteIds = currentFavs
            renderFilteredCards()
            return
        }
        executor.execute {
            PokemonEncounterStore.preload(this)
            PokemonFavoriteStore.preload(this)
            val currentFavs = PokemonFavoriteStore.getFavoriteIds(this).toList()
            val currentUnlocked = PokemonEncounterStore.getEncounteredIds(this)
            preloadLocalDetails(currentFavs)
            runOnUiThreadIfAlive {
                unlockedIds = currentUnlocked
                favoriteIds = currentFavs
                renderFilteredCards()
            }
        }
    }

    private fun preloadLocalDetails(ids: List<Int>) {
        for (id in ids) {
            if (!detailsById.containsKey(id)) {
                LocalPokedexStore.getPokemonDetail(id)?.let { detailsById[id] = it }
            }
        }
    }

    private fun configurarFiltroTipos() {
        btnFilterTypes.setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add(0, 0, 0, "Todos")
                PokemonTypeStyle.ALL_TYPES.forEachIndexed { index, typeName ->
                    menu.add(0, index + 1, index + 1, PokemonTypeStyle.displayLabel(typeName))
                }
                setOnMenuItemClickListener { item ->
                    if (item.itemId == 0) {
                        selectedType = null
                        btnFilterTypes.text = "Tipo  ▾"
                    } else {
                        val type = PokemonTypeStyle.ALL_TYPES[item.itemId - 1]
                        selectedType = type
                        btnFilterTypes.text = "${PokemonTypeStyle.displayLabel(type)}  ▾"
                    }
                    renderFilteredCards()
                    true
                }
            }.show()
        }
    }

    private fun configurarBusqueda() {
        findViewById<ImageView>(R.id.ivFavSearch).setOnClickListener {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            if (etSearch.visibility == View.VISIBLE) {
                etSearch.setText("")
                etSearch.visibility = View.GONE
                imm?.hideSoftInputFromWindow(etSearch.windowToken, 0)
            } else {
                etSearch.visibility = View.VISIBLE
                etSearch.requestFocus()
                imm?.showSoftInput(etSearch, 0)
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString().orEmpty()
                renderFilteredCards()
            }
        })
    }

    private fun loadFavoritesFromLocalStorage() {
        val generation = ++loadGeneration
        if (LocalPokedexStore.isLoaded && PokemonEncounterStore.isLoaded && PokemonFavoriteStore.isLoaded) {
            progressBar.visibility = View.GONE
            val savedFavorites = PokemonFavoriteStore.getFavoriteIds(this).toList()
            val savedUnlocked = PokemonEncounterStore.getEncounteredIds(this)
            preloadLocalDetails(savedFavorites)
            favoriteIds = savedFavorites
            unlockedIds = savedUnlocked
            renderFilteredCards()
            return
        }

        progressBar.visibility = if (LocalPokedexStore.isLoaded) View.GONE else View.VISIBLE
        tvEmpty.visibility = View.GONE

        executor.execute {
            PokemonEncounterStore.preload(this)
            PokemonFavoriteStore.preload(this)
            val savedFavorites = PokemonFavoriteStore.getFavoriteIds(this).toList()
            val savedUnlocked = PokemonEncounterStore.getEncounteredIds(this)
            preloadLocalDetails(savedFavorites)

            runOnUiThreadIfAlive {
                if (generation != loadGeneration) return@runOnUiThreadIfAlive
                progressBar.visibility = View.GONE
                favoriteIds = savedFavorites
                unlockedIds = savedUnlocked
                renderFilteredCards()
            }
        }
    }

    private fun renderFilteredCards() {
        if (favoriteIds.isEmpty()) {
            adapter.submitIds(emptyList())
            tvEmpty.text = "Aún no tienes Pokémon favoritos.\nMárcalos desde la Biblioteca para verlos aquí."
            tvEmpty.visibility = View.VISIBLE
            return
        }

        val visibleIds = filterFavoritePokemonIds(
            favoriteIds = favoriteIds,
            unlockedIds = unlockedIds,
            detailsById = detailsById,
            selectedType = selectedType,
            query = currentQuery
        )

        if (visibleIds.isEmpty()) {
            adapter.submitIds(emptyList())
            tvEmpty.text = "No hay Pokémon favoritos que coincidan con el filtro."
            tvEmpty.visibility = View.VISIBLE
            return
        }

        tvEmpty.visibility = View.GONE
        adapter.submitIds(visibleIds)
    }

    private inner class FavoriteViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvNum: TextView = itemView.findViewById(R.id.tvPokenum)
        val tvName: TextView = itemView.findViewById(R.id.tvPokename)
        val tvDesc: TextView = itemView.findViewById(R.id.tvDescripcionPokemon)
        val ivImage: ImageView = itemView.findViewById(R.id.ivPokeimage)
        val btnFav: ImageButton = itemView.findViewById(R.id.btnfav)
        val tvType1: TextView = itemView.findViewById(R.id.tvtype1)
        val tvType2: TextView = itemView.findViewById(R.id.tvtype2)
        @Volatile
        var boundSpriteUrl: String? = null
    }

    private inner class FavoritesAdapter : RecyclerView.Adapter<FavoriteViewHolder>() {

        private var ids: List<Int> = emptyList()

        init {
            setHasStableIds(true)
        }

        fun submitIds(newIds: List<Int>) {
            ids = newIds
            notifyDataSetChanged()
        }

        override fun getItemId(position: Int): Long = ids[position].toLong()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FavoriteViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.pokemon_tag, parent, false)
            val holder = FavoriteViewHolder(view)

            holder.btnFav.visibility = View.VISIBLE
            holder.btnFav.setImageResource(android.R.drawable.btn_star_big_on)
            holder.btnFav.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val pokemonId = ids[pos]
                PokemonFavoriteStore.setFavorite(this@Favorites, pokemonId, false)
                favoriteIds = favoriteIds.filterNot { it == pokemonId }
                renderFilteredCards()
            }

            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val pokemonId = ids[pos]
                if (pokemonId !in unlockedIds) {
                    Toast.makeText(this@Favorites, "Este Pokémon está bloqueado", Toast.LENGTH_LONG).show()
                } else {
                    val detail = detailsById[pokemonId]
                    openPokeInfo(
                        id = pokemonId,
                        name = detail?.name ?: "Pokémon #$pokemonId",
                        tipo1 = detail?.types?.getOrNull(0),
                        tipo2 = detail?.types?.getOrNull(1)
                    )
                }
            }

            return holder
        }

        override fun getItemCount(): Int = ids.size

        override fun onBindViewHolder(holder: FavoriteViewHolder, position: Int) {
            val pokemonId = ids[position]
            val detail = detailsById[pokemonId]
            val isLocked = pokemonId !in unlockedIds

            holder.tvNum.text = "#${pokemonId.toString().padStart(3, '0')}"

            if (isLocked) {
                holder.tvName.text = "???"
                holder.tvDesc.text = "Escanea este Pokémon para desbloquear"
                holder.ivImage.colorFilter = LOCKED_COLOR_FILTER
                bindLockedTypes(holder.tvType1, holder.tvType2)
            } else {
                holder.ivImage.clearColorFilter()
                holder.tvName.text = detail?.name ?: "Pokémon #$pokemonId"
                holder.tvDesc.text = if (detail != null) {
                    "Altura: ${detail.heightMeters} m • Peso: ${detail.weightKg} kg"
                } else {
                    "Sin datos locales"
                }
                bindUnlockedTypes(holder.tvType1, holder.tvType2, detail?.types.orEmpty())
            }

            bindSprite(holder, detail?.spriteUrl)
        }

        override fun onViewRecycled(holder: FavoriteViewHolder) {
            super.onViewRecycled(holder)
            holder.boundSpriteUrl = null
            holder.ivImage.setImageDrawable(null)
        }

        private fun bindSprite(holder: FavoriteViewHolder, spriteUrl: String?) {
            holder.boundSpriteUrl = spriteUrl
            if (spriteUrl.isNullOrBlank()) {
                holder.ivImage.setImageDrawable(null)
                return
            }

            val cached = PokemonImageCache.getFromMemory(spriteUrl, spriteTargetPx)
            if (cached != null) {
                holder.ivImage.setImageBitmap(cached)
                return
            }

            holder.ivImage.setImageDrawable(null)
            executor.execute {
                if (holder.boundSpriteUrl != spriteUrl) return@execute
                val bmp = runCatching {
                    PokemonImageCache.loadBitmap(spriteUrl, maxSizePx = spriteTargetPx)
                }.getOrNull() ?: return@execute

                runOnUiThreadIfAlive {
                    if (holder.boundSpriteUrl == spriteUrl) {
                        holder.ivImage.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun bindLockedTypes(tvType1: TextView, tvType2: TextView) {
        tvType1.visibility = View.VISIBLE
        tvType1.text = "???"
        ViewCompat.setBackgroundTintList(tvType1, LOCKED_BADGE_TINT)
        tvType2.visibility = View.GONE
    }

    private fun bindUnlockedTypes(tvType1: TextView, tvType2: TextView, types: List<String>) {
        val t1 = types.getOrNull(0)
        if (t1 != null) {
            tvType1.visibility = View.VISIBLE
            tvType1.text = t1.uppercase(Locale.US)
            ViewCompat.setBackgroundTintList(tvType1, PokemonTypeStyle.colorStateList(this, t1))
        } else {
            tvType1.visibility = View.GONE
        }

        val t2 = types.getOrNull(1)
        if (t2 != null) {
            tvType2.visibility = View.VISIBLE
            tvType2.text = t2.uppercase(Locale.US)
            ViewCompat.setBackgroundTintList(tvType2, PokemonTypeStyle.colorStateList(this, t2))
        } else {
            tvType2.visibility = View.GONE
        }
    }

    private fun openPokeInfo(id: Int, name: String, tipo1: String?, tipo2: String?) {
        startActivity(
            Intent(this, pokeinfo::class.java).apply {
                putExtra("pokemonId", id)
                putExtra("nombre", name)
                putExtra("tipo1", tipo1)
                putExtra("tipo2", tipo2)
            }
        )
    }

    private fun dp(valor: Int): Int = (valor * resources.displayMetrics.density).toInt()

    private inline fun runOnUiThreadIfAlive(crossinline block: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                block()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        rvFavorites.adapter = null
        executor.shutdownNow()
    }

    companion object {
        private const val SPRITE_TARGET_DP = 72
        private val LOCKED_COLOR_FILTER = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
        private val LOCKED_BADGE_TINT = ColorStateList.valueOf(Color.parseColor("#8C8C8C"))
    }
}
