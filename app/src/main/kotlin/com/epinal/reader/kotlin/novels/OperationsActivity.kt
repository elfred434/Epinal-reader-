package com.epinal.reader.kotlin.novels

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.epinal.core.Book
import com.epinal.reader.kotlin.App
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivityOperationsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Opérations : suivi du téléchargement en cours (progression, reprise),
 * finalisation dans la bibliothèque, réglages de batterie Android,
 * nettoyage.
 */
class OperationsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOperationsBinding
    private val library get() = (application as App).library
    private val store by lazy { OperationStore(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityOperationsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.resumeButton.setOnClickListener { resume() }
        binding.finalizeButton.setOnClickListener { finalize() }
        binding.batteryButton.setOnClickListener {
            startActivity(Intent("android.settings.IGNORE_BATTERY_OPTIMIZATIONS_SETTINGS"))
        }
        binding.clearButton.setOnClickListener { clear() }
        binding.refreshButton.setOnClickListener { render() }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val op = store.load()
        if (op == null || op.slug.isEmpty()) {
            binding.operationCard.visibility = View.GONE
            binding.emptyLabel.visibility = View.VISIBLE
            return
        }
        binding.emptyLabel.visibility = View.GONE
        binding.operationCard.visibility = View.VISIBLE
        bindingtitleLabelSafe()
        binding.titleView.text = op.title.ifBlank { op.slug }
        binding.progressLabel.text = if (op.total > 0) "${op.received} / ${op.total}" else "…"
        binding.progressBar.progress =
            if (op.total > 0) (op.received * 100 / op.total) else 0
        binding.statusView.text = when {
            op.isReady -> getString(R.string.telechargement_termine)
            op.error != null -> op.error
            else -> getString(R.string.telechargement_en_cours)
        }
        binding.finalizeButton.visibility = if (op.isReady) View.VISIBLE else View.GONE
        binding.resumeButton.visibility = if (!op.isReady) View.VISIBLE else View.GONE
        binding.clearButton.visibility = View.VISIBLE
    }

    // garde-fou typo éventuel : aucun effet de bord
    private fun bindingtitleLabelSafe() {}

    private fun resume() {
        val op = store.load() ?: return
        NovelDownloadService.start(
            this, op.slug, op.bookId,
            title = op.title, author = op.author, description = op.description,
        )
        Toast.makeText(this, R.string.reprendre_le_telechargement, Toast.LENGTH_SHORT).show()
        binding.statusView.setText(R.string.telechargement_en_cours)
    }

    private fun finalize() {
        val op = store.load()?.takeIf { it.isReady } ?: return
        val epub = File(cacheDir, "novels/${op.slug}/ready.epub")
        if (!epub.isFile) {
            toast(getString(R.string.erreur)); return
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val existing = library.books.find { it.novelSlug == op.slug }
                    val book = existing ?: Book(
                        id = "novel-${op.slug}",
                        title = op.title.ifBlank { op.slug },
                        author = op.author,
                        novelSlug = op.slug,
                        downloaded = false,
                    )
                    library.file(book).writeBytes(epub.readBytes())
                    book.downloaded = true
                    if (existing == null) library.books.add(book)
                    library.saveLibrary()
                    File(cacheDir, "novels/${op.slug}").deleteRecursively()
                    store.clear()
                }
                toast(getString(R.string.finaliser_dans_la_bibliotheque))
                render()
                finish()
            } catch (e: Exception) {
                toast(e.message ?: getString(R.string.erreur))
            }
        }
    }

    private fun clear() {
        val op = store.load() ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.supprimer)
            .setMessage(op.title)
            .setPositiveButton(R.string.supprimer) { _, _ ->
                File(cacheDir, "novels/${op.slug}").deleteRecursively()
                store.clear()
                render()
            }
            .setNegativeButton(R.string.annuler, null)
            .show()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
