package com.example.scandex

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class others : AppCompatActivity() {

    private lateinit var rvOthers: RecyclerView
    private lateinit var progressBar: ProgressBar
    private lateinit var etSearch: EditText
    private lateinit var btnFilter: TextView
    private lateinit var tvEmpty: TextView

    private val executor = Executors.newFixedThreadPool(4)
    private val filterGen = AtomicInteger(0)
    private var allEntries: List<OtherEntrySummary> = emptyList()
    private var currentFilter: OtherEntryType? = null
    private var currentQuery: String = ""

    private lateinit var adapter: OthersAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_others)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        rvOthers = findViewById(R.id.rvOthers)
        progressBar = findViewById(R.id.progressBarOthers)
        etSearch = findViewById(R.id.etSearchOthers)
        btnFilter = findViewById(R.id.btnFilterOthers)
        tvEmpty = findViewById(R.id.tvEmptyOthers)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        adapter = OthersAdapter()
        rvOthers.layoutManager = LinearLayoutManager(this)
        rvOthers.setHasFixedSize(true)
        rvOthers.setItemViewCacheSize(14)
        rvOthers.adapter = adapter

        configurarFiltro()
        configurarBusqueda()
        cargarCatalogo()
    }

    private fun configurarFiltro() {
        btnFilter.setOnClickListener { view ->
            PopupMenu(this, view).apply {
                menu.add(0, 0, 0, "Todos")
                menu.add(0, 1, 1, "Objetos")
                menu.add(0, 2, 2, "Habilidades")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> {
                            currentFilter = OtherEntryType.ITEM
                            btnFilter.text = "Objetos  ▾"
                        }
                        2 -> {
                            currentFilter = OtherEntryType.ABILITY
                            btnFilter.text = "Habilidades  ▾"
                        }
                        else -> {
                            currentFilter = null
                            btnFilter.text = "Todos  ▾"
                        }
                    }
                    renderFilteredList()
                    true
                }
            }.show()
        }
    }

    private fun configurarBusqueda() {
        findViewById<ImageView>(R.id.ivOthersSearch).setOnClickListener {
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
                renderFilteredList()
            }
        })
    }

    private fun cargarCatalogo() {
        if (OthersApiHelper.isLoaded) {
            progressBar.visibility = View.GONE
            tvEmpty.visibility = View.GONE
            allEntries = OthersApiHelper.fetchAllEntries()
            applyFilteredEntries(allEntries)
            return
        }

        progressBar.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE
        executor.execute {
            try {
                val entries = OthersApiHelper.fetchAllEntries()
                enPantalla {
                    progressBar.visibility = View.GONE
                    allEntries = entries
                    renderFilteredList()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error al cargar objetos y habilidades", e)
                enPantalla {
                    progressBar.visibility = View.GONE
                    tvEmpty.visibility = View.VISIBLE
                    tvEmpty.text = "No se pudo cargar el catálogo local."
                    Toast.makeText(this, "No se pudo cargar el catálogo local", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun renderFilteredList() {
        val snapshot = allEntries
        val filter = currentFilter
        val query = currentQuery
        val gen = filterGen.incrementAndGet()

        if (filter == null && query.isBlank()) {
            applyFilteredEntries(snapshot)
            return
        }

        // Filtrar 2,537 entradas fuera del hilo UI para no perder frames al escribir
        executor.execute {
            val filtered = OthersApiHelper.filterEntries(snapshot, filter, query)
            if (filterGen.get() != gen) return@execute
            enPantalla {
                if (filterGen.get() == gen) {
                    applyFilteredEntries(filtered)
                }
            }
        }
    }

    private fun applyFilteredEntries(filtered: List<OtherEntrySummary>) {
        if (filtered.isEmpty()) {
            adapter.submitEntries(emptyList())
            tvEmpty.visibility = View.VISIBLE
            tvEmpty.text = if (allEntries.isEmpty()) {
                "No se pudo cargar el catálogo local."
            } else {
                "No se encontraron resultados."
            }
            return
        }

        tvEmpty.visibility = View.GONE
        adapter.submitEntries(filtered)
    }

    private inner class OtherViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val ivIcon: ImageView = itemView.findViewById(R.id.ivOtherIcon)
        val tvName: TextView = itemView.findViewById(R.id.tvOtherName)
        val tvCategory: TextView = itemView.findViewById(R.id.tvOtherCategory)
        @Volatile
        var boundSpriteUrl: String? = null
    }

    private inner class OthersAdapter : RecyclerView.Adapter<OtherViewHolder>() {

        private var entries: List<OtherEntrySummary> = emptyList()

        init {
            setHasStableIds(true)
        }

        fun submitEntries(newEntries: List<OtherEntrySummary>) {
            entries = newEntries
            notifyDataSetChanged()
        }

        override fun getItemId(position: Int): Long {
            val e = entries[position]
            val prefix = if (e.type == OtherEntryType.ABILITY) 1_000_000L else 0L
            return prefix + e.id.toLong()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): OtherViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_other, parent, false)
            val holder = OtherViewHolder(view)
            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    mostrarDialogoDetalle(OthersApiHelper.fetchEntryDetail(entries[pos]))
                }
            }
            return holder
        }

        override fun getItemCount(): Int = entries.size

        override fun onBindViewHolder(holder: OtherViewHolder, position: Int) {
            val entry = entries[position]
            val cached = OthersApiHelper.getCachedDetail(entry.url)
            holder.tvName.text = cached?.let { formatTitle(it.localizedName, it.displayName) } ?: entry.displayName
            holder.tvCategory.text = entry.type.label
            ViewCompat.setBackgroundTintList(
                holder.tvCategory,
                if (entry.type == OtherEntryType.ITEM) ITEM_BADGE_TINT else ABILITY_BADGE_TINT
            )

            if (entry.type == OtherEntryType.ABILITY) {
                holder.boundSpriteUrl = null
                holder.ivIcon.visibility = View.GONE
                holder.ivIcon.setImageDrawable(null)
            } else {
                holder.ivIcon.visibility = View.VISIBLE
                bindIcon(holder, cached?.spriteUrl ?: entry.spriteUrl)
            }
        }

        override fun onViewRecycled(holder: OtherViewHolder) {
            super.onViewRecycled(holder)
            holder.boundSpriteUrl = null
            holder.ivIcon.setImageDrawable(null)
        }

        private fun bindIcon(holder: OtherViewHolder, spriteUrl: String?) {
            holder.boundSpriteUrl = spriteUrl
            if (spriteUrl.isNullOrBlank()) {
                holder.ivIcon.setImageResource(R.mipmap.ic_launcher)
                return
            }

            val cached = PokemonImageCache.getFromMemory(spriteUrl, 96)
            if (cached != null) {
                holder.ivIcon.setImageBitmap(cached)
                return
            }

            holder.ivIcon.setImageDrawable(null)
            executor.execute {
                if (holder.boundSpriteUrl != spriteUrl) return@execute
                val bitmap = runCatching { OthersApiHelper.downloadSprite(spriteUrl) }.getOrNull()
                    ?: return@execute
                enPantalla {
                    if (holder.boundSpriteUrl == spriteUrl) {
                        holder.ivIcon.setImageBitmap(bitmap)
                    }
                }
            }
        }
    }

    private fun mostrarDialogoDetalle(detail: OtherEntryDetail) {
        AlertDialog.Builder(this)
            .setTitle(formatTitle(detail.localizedName, detail.displayName))
            .setMessage("${detail.subtitle}\n\n${detail.description}")
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun formatTitle(localized: String, english: String): String =
        if (localized.equals(english, ignoreCase = true)) localized else "$localized ($english)"

    private fun enPantalla(accion: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                accion()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        rvOthers.adapter = null
        executor.shutdownNow()
    }

    companion object {
        private const val TAG = "OthersActivity"
        private val ITEM_BADGE_TINT = ColorStateList.valueOf(Color.parseColor("#EE8130"))
        private val ABILITY_BADGE_TINT = ColorStateList.valueOf(Color.parseColor("#6390F0"))
    }
}
