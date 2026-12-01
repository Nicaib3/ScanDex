package com.example.scandex

import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class pokemonlibrary : AppCompatActivity() {

    private data class LibraryItem(
        val id: Int,
        val numLabel: String,
        val name: String,
        val descLabel: String,
        val tipo1: String?,
        val tipo2: String?,
        val spriteUrl: String?
    )

    private lateinit var rvPokemon: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var layoutTeamPickerBar: LinearLayout
    private lateinit var tvTeamPickerCount: TextView

    private val executor: ExecutorService = Executors.newFixedThreadPool(4)
    private var isTeamPickerMode = false
    private val selectedTeamIds = mutableListOf<Int>()
    private var unlockedIds: Set<Int> = emptySet()
    private var favoriteIds: MutableSet<Int> = mutableSetOf()
    private var spriteTargetPx: Int = 96
    private var skipNextResume = true

    private lateinit var adapter: PokemonLibraryAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_pokemonlibrary)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        rvPokemon = findViewById(R.id.rvPokemon)
        progressBar = findViewById(R.id.progressBar)
        layoutTeamPickerBar = findViewById(R.id.layoutTeamPickerBar)
        tvTeamPickerCount = findViewById(R.id.tvTeamPickerCount)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        spriteTargetPx = dp(SPRITE_TARGET_DP)

        isTeamPickerMode = intent.getBooleanExtra(EXTRA_TEAM_PICKER_MODE, false)
        intent.getIntArrayExtra(EXTRA_SELECTED_POKEMON_IDS)?.forEach { id ->
            if (id > 0 && id !in selectedTeamIds && selectedTeamIds.size < PokemonTeamStore.MAX_TEAM_SIZE) {
                selectedTeamIds.add(id)
            }
        }
        configurarModoSeleccionEquipo()

        adapter = PokemonLibraryAdapter()
        rvPokemon.layoutManager = LinearLayoutManager(this)
        rvPokemon.setHasFixedSize(true)
        rvPokemon.setItemViewCacheSize(12)
        rvPokemon.adapter = adapter

        loadGen1Pokemon()
    }

    override fun onResume() {
        super.onResume()
        if (skipNextResume) {
            skipNextResume = false
            return
        }
        if (!isTeamPickerMode) {
            if (PokemonEncounterStore.isLoaded && PokemonFavoriteStore.isLoaded) {
                val latestUnlocked = PokemonEncounterStore.getEncounteredIds(this)
                val latestFavs = PokemonFavoriteStore.getFavoriteIds(this).toMutableSet()
                if (latestUnlocked != unlockedIds || latestFavs != favoriteIds) {
                    unlockedIds = latestUnlocked
                    favoriteIds = latestFavs
                    adapter.notifyDataSetChanged()
                }
            } else {
                executor.execute {
                    val latestUnlocked = PokemonEncounterStore.getEncounteredIds(this)
                    val latestFavs = PokemonFavoriteStore.getFavoriteIds(this).toMutableSet()
                    enPantalla {
                        if (latestUnlocked != unlockedIds || latestFavs != favoriteIds) {
                            unlockedIds = latestUnlocked
                            favoriteIds = latestFavs
                            adapter.notifyDataSetChanged()
                        }
                    }
                }
            }
        }
    }

    private fun configurarModoSeleccionEquipo() {
        layoutTeamPickerBar.visibility = if (isTeamPickerMode) View.VISIBLE else View.GONE
        if (!isTeamPickerMode) return
        actualizarContadorEquipo()
        findViewById<Button>(R.id.btnTeamPickerDone).setOnClickListener {
            setResult(RESULT_OK, Intent().putExtra(EXTRA_SELECTED_POKEMON_IDS, selectedTeamIds.toIntArray()))
            finish()
        }
    }

    private fun actualizarContadorEquipo() {
        tvTeamPickerCount.text = "Seleccionados: ${selectedTeamIds.size} / ${PokemonTeamStore.MAX_TEAM_SIZE}"
    }

    private fun loadGen1Pokemon() {
        // Si ya está precargado en RAM, pintamos en el primer frame sin saltar a otro hilo
        if (LocalPokedexStore.isLoaded && PokemonEncounterStore.isLoaded && PokemonFavoriteStore.isLoaded) {
            progressBar.visibility = View.GONE
            unlockedIds = PokemonEncounterStore.getEncounteredIds(this)
            favoriteIds = PokemonFavoriteStore.getFavoriteIds(this).toMutableSet()
            adapter.submitItems(buildLibraryItems())
            return
        }

        progressBar.visibility = if (LocalPokedexStore.isLoaded) View.GONE else View.VISIBLE
        executor.execute {
            try {
                PokemonEncounterStore.preload(this)
                PokemonFavoriteStore.preload(this)
                val currentUnlocked = PokemonEncounterStore.getEncounteredIds(this)
                val currentFavs = PokemonFavoriteStore.getFavoriteIds(this).toMutableSet()
                val items = buildLibraryItems()
                enPantalla {
                    progressBar.visibility = View.GONE
                    unlockedIds = currentUnlocked
                    favoriteIds = currentFavs
                    adapter.submitItems(items)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error al cargar la lista de Pokémon", e)
                enPantalla {
                    progressBar.visibility = View.GONE
                    mostrarMensaje("No se pudo cargar la Pokédex local")
                }
            }
        }
    }

    private fun buildLibraryItems(): List<LibraryItem> {
        val pokemonList = PokeApiService.fetchGen1PokemonList()
        return pokemonList.map { summary ->
            val detail = LocalPokedexStore.getPokemonDetail(summary.id)
            val idStr = summary.id.toString().padStart(3, '0')
            LibraryItem(
                id = summary.id,
                numLabel = "#$idStr",
                name = detail?.name ?: summary.name,
                descLabel = if (detail != null) {
                    "Altura: ${detail.heightMeters} m • Peso: ${detail.weightKg} kg"
                } else {
                    "Generación I"
                },
                tipo1 = detail?.types?.getOrNull(0),
                tipo2 = detail?.types?.getOrNull(1),
                spriteUrl = detail?.spriteUrl
            )
        }
    }

    private fun alternarPokemonEnEquipo(pokemonId: Int, position: Int) {
        if (!selectedTeamIds.remove(pokemonId)) {
            if (selectedTeamIds.size >= PokemonTeamStore.MAX_TEAM_SIZE) {
                Toast.makeText(this, "Máximo ${PokemonTeamStore.MAX_TEAM_SIZE} Pokémon por equipo", Toast.LENGTH_SHORT).show()
                return
            }
            selectedTeamIds.add(pokemonId)
        }
        actualizarContadorEquipo()
        adapter.notifyItemChanged(position)
    }

    private fun estaBloqueado(pokemonId: Int): Boolean =
        if (isTeamPickerMode) false else pokemonId !in unlockedIds

    private fun openPokeInfo(item: LibraryItem) {
        if (estaBloqueado(item.id)) {
            mostrarMensaje("Este Pokémon está bloqueado")
            return
        }
        val intent = Intent(this, pokeinfo::class.java)
        intent.putExtra("pokemonId", item.id)
        intent.putExtra("nombre", item.name)
        if (!item.tipo1.isNullOrBlank()) intent.putExtra("tipo1", item.tipo1)
        if (!item.tipo2.isNullOrBlank()) intent.putExtra("tipo2", item.tipo2)
        startActivity(intent)
    }

    private inner class PokemonViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvNum: TextView = itemView.findViewById(R.id.tvPokenum)
        val tvName: TextView = itemView.findViewById(R.id.tvPokename)
        val tvDesc: TextView = itemView.findViewById(R.id.tvDescripcionPokemon)
        val tvType1: TextView = itemView.findViewById(R.id.tvtype1)
        val tvType2: TextView = itemView.findViewById(R.id.tvtype2)
        val btnFav: ImageButton = itemView.findViewById(R.id.btnfav)
        val btnTeamToggle: TextView = itemView.findViewById(R.id.btnTeamToggle)
        val ivImage: ImageView = itemView.findViewById(R.id.ivPokeimage)
        val toggleBg: GradientDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        @Volatile
        var boundSpriteUrl: String? = null
    }

    private inner class PokemonLibraryAdapter : RecyclerView.Adapter<PokemonViewHolder>() {

        private var items: List<LibraryItem> = emptyList()

        init {
            setHasStableIds(true)
        }

        fun submitItems(newItems: List<LibraryItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getItemId(position: Int): Long = items[position].id.toLong()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PokemonViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.pokemon_tag, parent, false)
            val holder = PokemonViewHolder(view)

            if (isTeamPickerMode) {
                holder.btnFav.visibility = View.GONE
                holder.btnTeamToggle.visibility = View.VISIBLE
                holder.btnTeamToggle.background = holder.toggleBg
                val toggleClick = View.OnClickListener {
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        alternarPokemonEnEquipo(items[pos].id, pos)
                    }
                }
                holder.btnTeamToggle.setOnClickListener(toggleClick)
                holder.itemView.setOnClickListener(toggleClick)
            } else {
                holder.btnFav.visibility = View.VISIBLE
                holder.btnTeamToggle.visibility = View.GONE
                holder.btnFav.setOnClickListener {
                    val pos = holder.bindingAdapterPosition
                    if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                    val item = items[pos]
                    if (estaBloqueado(item.id)) {
                        mostrarMensaje("Este Pokémon está bloqueado")
                        return@setOnClickListener
                    }
                    val nuevoEstado = PokemonFavoriteStore.toggleFavorite(this@pokemonlibrary, item.id)
                    if (nuevoEstado) favoriteIds.add(item.id) else favoriteIds.remove(item.id)
                    holder.btnFav.setImageResource(
                        if (nuevoEstado) android.R.drawable.btn_star_big_on
                        else android.R.drawable.btn_star_big_off
                    )
                }
                holder.itemView.setOnClickListener {
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        openPokeInfo(items[pos])
                    }
                }
            }

            return holder
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: PokemonViewHolder, position: Int) {
            val item = items[position]
            val locked = estaBloqueado(item.id)

            holder.tvNum.text = item.numLabel
            holder.tvName.text = item.name
            holder.tvDesc.text = item.descLabel
            holder.tvType1.text = item.tipo1.orEmpty()
            holder.tvType2.text = item.tipo2.orEmpty()

            if (locked) {
                holder.ivImage.colorFilter = LOCKED_COLOR_FILTER
                holder.tvName.visibility = View.INVISIBLE
                holder.tvDesc.visibility = View.INVISIBLE
                holder.tvType1.visibility = View.INVISIBLE
                holder.tvType2.visibility = View.INVISIBLE
            } else {
                holder.ivImage.clearColorFilter()
                holder.tvName.visibility = View.VISIBLE
                holder.tvDesc.visibility = View.VISIBLE
                holder.tvType1.visibility = if (item.tipo1 != null) View.VISIBLE else View.GONE
                holder.tvType2.visibility = if (item.tipo2 != null) View.VISIBLE else View.GONE
            }

            if (isTeamPickerMode) {
                val seleccionado = item.id in selectedTeamIds
                holder.btnTeamToggle.text = if (seleccionado) "-" else "+"
                holder.toggleBg.setColor(if (seleccionado) COLOR_REMOVE else COLOR_ADD)
            } else {
                val isFav = !locked && item.id in favoriteIds
                holder.btnFav.setImageResource(
                    if (isFav) android.R.drawable.btn_star_big_on
                    else android.R.drawable.btn_star_big_off
                )
            }

            bindSprite(holder, item.spriteUrl)
        }

        override fun onViewRecycled(holder: PokemonViewHolder) {
            super.onViewRecycled(holder)
            holder.boundSpriteUrl = null
            holder.ivImage.setImageDrawable(null)
        }

        private fun bindSprite(holder: PokemonViewHolder, spriteUrl: String?) {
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
                // Si el usuario siguió haciendo fling y la vista ya se recicló, cancelar sin decodificar
                if (holder.boundSpriteUrl != spriteUrl) return@execute
                val bmp = runCatching {
                    PokemonImageCache.loadBitmap(spriteUrl, maxSizePx = spriteTargetPx)
                }.getOrNull() ?: return@execute

                enPantalla {
                    if (holder.boundSpriteUrl == spriteUrl) {
                        holder.ivImage.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun dp(valor: Int): Int = (valor * resources.displayMetrics.density).toInt()

    private fun enPantalla(accion: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                accion()
            }
        }
    }

    private fun mostrarMensaje(texto: String) {
        Toast.makeText(this, texto, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        rvPokemon.adapter = null
        executor.shutdownNow()
    }

    companion object {
        private const val TAG = "PokemonLibrary"
        private const val SPRITE_TARGET_DP = 72
        private val COLOR_REMOVE = Color.parseColor("#E53935")
        private val COLOR_ADD = Color.parseColor("#43A047")
        private val LOCKED_COLOR_FILTER = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
        const val EXTRA_TEAM_PICKER_MODE = "teamPickerMode"
        const val EXTRA_SELECTED_POKEMON_IDS = "selectedPokemonIds"
    }
}
