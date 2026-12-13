package com.epinal.reader.kotlin.novels

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.epinal.core.NovelApi
import com.epinal.core.OnlineNovel
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivityNovelsBinding
import com.epinal.reader.kotlin.databinding.ItemNovelBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Catalogue « Romans en ligne » : recherche paginée, chargement au défilement,
 * accès à la fiche de chaque roman.
 */
class NovelsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNovelsBinding
    private val api by lazy { NovelApi() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val items = mutableListOf<OnlineNovel>()
    private lateinit var adapter: NovelAdapter
    private var page = 1
    private var hasMore = true
    private var loading = false
    private var search = ""
    private var staleSeen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityNovelsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = NovelAdapter(items) { novel -> openDetail(novel) }
        binding.novelList.layoutManager = LinearLayoutManager(this)
        binding.novelList.adapter = adapter
        binding.novelList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || loading || !hasMore) return
                val lm = recyclerView.layoutManager as LinearLayoutManager
                if (lm.findLastVisibleItemPosition() >= items.size - 5) loadPage(reset = false)
            }
        })

        binding.searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                search = s?.toString() ?: ""
                loadPage(reset = true)
            }
        })
        binding.retryButton.setOnClickListener { loadPage(reset = true) }

        loadPage(reset = true)
    }

    private fun loadPage(reset: Boolean) {
        if (loading) return
        if (reset) { page = 1; hasMore = true }
        if (!hasMore) return
        loading = true
        binding.retryButton.visibility = View.GONE
        binding.progress.visibility = View.VISIBLE
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { api.browse(page, search) }
                if (reset) items.clear()
                items.addAll(result.novels)
                hasMore = result.hasMore
                if (result.stale && !staleSeen) {
                    staleSeen = true
                    Toast.makeText(this@NovelsActivity, R.string.erreur_service, Toast.LENGTH_SHORT).show()
                }
                page++
                adapter.notifyDataSetChanged()
                binding.emptyLabel.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            } catch (e: Exception) {
                binding.retryButton.visibility = View.VISIBLE
                Toast.makeText(this@NovelsActivity, e.message ?: getString(R.string.erreur_service), Toast.LENGTH_LONG).show()
            } finally {
                loading = false
                binding.progress.visibility = View.GONE
            }
        }
    }

    private fun openDetail(novel: OnlineNovel) {
        val json = JSONObject()
            .put("slug", novel.slug)
            .put("title", novel.title)
            .put("author", novel.author)
            .put("description", novel.description)
            .put("chapterCount", novel.chapterCount)
            .put("coverUrl", novel.coverUrl)
        startActivity(
            Intent(this, NovelDetailActivity::class.java)
                .putExtra(NovelDetailActivity.EXTRA_NOVEL, json.toString()),
        )
    }

    class NovelAdapter(
        private val items: List<OnlineNovel>,
        private val onClick: (OnlineNovel) -> Unit,
    ) : RecyclerView.Adapter<NovelAdapter.Holder>() {
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemNovelBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

        inner class Holder(private val vb: ItemNovelBinding) : RecyclerView.ViewHolder(vb.root) {
            fun bind(novel: OnlineNovel) {
                vb.titleView.text = novel.title
                vb.authorView.text = novel.author
                vb.countView.text = vb.root.context.getString(R.string.chapitres_compteur, novel.chapterCount)
                vb.root.setOnClickListener { onClick(novel) }
            }
        }
    }
}
