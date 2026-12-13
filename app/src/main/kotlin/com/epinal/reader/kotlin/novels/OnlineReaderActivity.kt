package com.epinal.reader.kotlin.novels

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.epinal.core.NovelApi
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivityOnlineReaderBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lecture en ligne d'un chapitre (connexion requise) : chapitre précédent /
 * suivant, texte du service, avertissement si la réponse est périmée.
 */
class OnlineReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnlineReaderBinding
    private val api by lazy { NovelApi() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var slug: String = ""
    private var chapterNumbers: List<Double> = emptyList()
    private var currentIndex: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityOnlineReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
        supportActionBar?.title = intent.getStringExtra(EXTRA_TITLE)

        slug = intent.getStringExtra(EXTRA_SLUG) ?: run { finish(); return }
        val startChapter = intent.getDoubleExtra(EXTRA_CHAPTER, -1.0)

        binding.previousButton.setOnClickListener { step(-1) }
        binding.nextButton.setOnClickListener { step(1) }

        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { api.chapters(slug) }
                chapterNumbers = result.chapters.sortedBy { it.number }.map { it.number }
                currentIndex = if (startChapter >= 0) {
                    chapterNumbers.indexOf(startChapter).coerceAtLeast(0)
                } else 0
                if (chapterNumbers.isEmpty()) {
                    Toast.makeText(this@OnlineReaderActivity, R.string.aucun_resultat, Toast.LENGTH_LONG).show()
                    finish(); return@launch
                }
                loadChapter()
            } catch (e: Exception) {
                Toast.makeText(this@OnlineReaderActivity, e.message ?: getString(R.string.erreur_service), Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun step(delta: Int) {
        val next = currentIndex + delta
        if (next < 0 || next >= chapterNumbers.size) return
        currentIndex = next
        loadChapter()
    }

    private fun loadChapter() {
        val number = chapterNumbers[currentIndex]
        binding.progress.visibility = android.view.View.VISIBLE
        binding.chapterText.text = ""
        binding.chapterLabel.text = "${currentIndex + 1} / ${chapterNumbers.size}"
        binding.previousButton.alpha = if (currentIndex == 0) 0.3f else 1f
        binding.nextButton.alpha = if (currentIndex == chapterNumbers.lastIndex) 0.3f else 1f
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { api.content(slug, number) }
                binding.chapterText.text = result.paragraphs.joinToString("\n\n")
                if (result.stale) {
                    Toast.makeText(this@OnlineReaderActivity, R.string.erreur_service, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this@OnlineReaderActivity, e.message ?: getString(R.string.erreur_service), Toast.LENGTH_LONG).show()
            } finally {
                binding.progress.visibility = android.view.View.GONE
            }
        }
    }

    companion object {
        const val EXTRA_SLUG = "slug"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CHAPTER = "chapter"
    }
}
