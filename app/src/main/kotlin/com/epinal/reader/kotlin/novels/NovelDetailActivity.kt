package com.epinal.reader.kotlin.novels

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import com.epinal.core.Book
import com.epinal.core.NovelApi
import com.epinal.core.OnlineChapter
import com.epinal.reader.kotlin.App
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivityNovelDetailBinding
import com.epinal.reader.kotlin.databinding.ItemChapterBinding
import com.epinal.reader.kotlin.update.BookUpdateReviewActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Fiche d'un roman : chapitres, « Ajouter à ma bibliothèque », « Télécharger
 * les chapitres », « Vérifier la suite » (comparaison d'éditions), lecture
 * en ligne.
 */
class NovelDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNovelDetailBinding
    private val library get() = (application as App).library
    private val api by lazy { NovelApi() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var novel: com.epinal.core.OnlineNovel
    private var chapters: List<OnlineChapter> = emptyList()
    private lateinit var adapter: ChapterAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityNovelDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        val json = try { JSONObject(intent.getStringExtra(EXTRA_NOVEL) ?: "") } catch (_: Exception) { null }
        if (json == null) { finish(); return }
        novel = com.epinal.core.OnlineNovel(
            slug = NovelApi.validSlug(json.getString("slug")),
            title = json.optString("title"),
            author = json.optString("author"),
            description = json.optString("description"),
            chapterCount = json.optInt("chapterCount"),
            coverUrl = json.optString("coverUrl"),
        )

        supportActionBar?.title = novel.title
        binding.descriptionView.text = novel.description
        binding.authorView.text = novel.author

        adapter = ChapterAdapter { chapter -> openOnlineReader(chapter) }
        binding.chapterList.layoutManager = LinearLayoutManager(this)
        binding.chapterList.adapter = adapter

        binding.addButton.setOnClickListener { addOnly() }
        binding.downloadButton.setOnClickListener { download() }
        binding.verifyButton.setOnClickListener { verifySuite() }
        binding.onlineButton.setOnClickListener { openOnlineReader(null) }

        loadChapters()
        refreshButtons()
    }

    private fun localBook(): Book? = library.books.find { it.novelSlug == novel.slug }

    private fun refreshButtons() {
        val book = localBook()
        binding.addButton.isEnabled = book == null
        binding.addButton.alpha = if (book == null) 1f else 0.4f
        binding.verifyButton.visibility = if (book != null && book.downloaded) View.VISIBLE else View.GONE
        binding.downloadButton.text = getString(
            if (book?.downloaded == false) R.string.telecharger_les_chapitres
            else R.string.telecharger_les_chapitres,
        )
    }

    private fun addOnly() {
        if (localBook() != null) return
        val book = Book(
            id = "novel-${novel.slug}",
            title = novel.title,
            author = novel.author,
            novelSlug = novel.slug,
            downloaded = false,
        )
        library.books.add(book)
        library.saveLibrary()
        toast(getString(R.string.ajouter_a_ma_bibliotheque))
        refreshButtons()
    }

    private fun download() {
        val book = localBook() ?: run { addOnly(); localBook() } ?: return
        NovelDownloadService.start(
            this, novel.slug, book.id,
            title = novel.title, author = novel.author, description = novel.description,
        )
        toast(getString(R.string.telechargement_en_cours))
    }

    private fun verifySuite() {
        val book = localBook() ?: return
        if (!book.downloaded || !library.file(book).isFile) return
        toast(getString(R.string.verifier_la_suite))
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val fresh = api.chapters(novel.slug, requireFresh = true)
                    val contents = fresh.chapters.associate { chapter ->
                        val content = api.content(novel.slug, chapter.number)
                        chapter.number to content.paragraphs
                    }
                    val epub = NovelApi.buildOnlineEpub(novel, fresh.chapters, contents)
                    val out = File(cacheDir, "check-${novel.slug}.epub")
                    out.writeBytes(epub)
                    out
                }
                startActivity(
                    Intent(this@NovelDetailActivity, BookUpdateReviewActivity::class.java)
                        .putExtra(BookUpdateReviewActivity.EXTRA_BOOK_ID, book.id)
                        .putExtra(BookUpdateReviewActivity.EXTRA_NEW_URI, android.net.Uri.fromFile(result).toString()),
                )
            } catch (e: Exception) {
                MaterialAlertDialogBuilder(this@NovelDetailActivity)
                    .setTitle(R.string.erreur)
                    .setMessage(e.message)
                    .setPositiveButton(R.string.ok, null)
                    .show()
            }
        }
    }

    private fun openOnlineReader(chapter: OnlineChapter?) {
        val intent = Intent(this, OnlineReaderActivity::class.java)
            .putExtra(OnlineReaderActivity.EXTRA_SLUG, novel.slug)
            .putExtra(OnlineReaderActivity.EXTRA_TITLE, novel.title)
        if (chapter != null) intent.putExtra(OnlineReaderActivity.EXTRA_CHAPTER, chapter.number)
        startActivity(intent)
    }

    private fun loadChapters() {
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { api.chapters(novel.slug) }
                chapters = result.chapters.sortedBy { it.number }
                adapter.submit(chapters)
                binding.emptyLabel.visibility = if (chapters.isEmpty()) View.VISIBLE else View.GONE
            } catch (e: Exception) {
                toast(e.message ?: getString(R.string.erreur_service))
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    class ChapterAdapter(
        private val onClick: (OnlineChapter) -> Unit,
    ) : RecyclerView.Adapter<ChapterAdapter.Holder>() {
        private val items = mutableListOf<OnlineChapter>()
        fun submit(newItems: List<OnlineChapter>) {
            items.clear(); items.addAll(newItems); notifyDataSetChanged()
        }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemChapterBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

        inner class Holder(private val vb: ItemChapterBinding) : RecyclerView.ViewHolder(vb.root) {
            fun bind(chapter: OnlineChapter) {
                vb.chapterLabel.text = "${chapter.numberLabel()}. ${chapter.title}"
                vb.root.setOnClickListener { onClick(chapter) }
            }
        }
    }

    companion object {
        const val EXTRA_NOVEL = "novel"
    }
}
