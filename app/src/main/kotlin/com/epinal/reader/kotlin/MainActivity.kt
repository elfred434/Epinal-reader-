package com.epinal.reader.kotlin

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.epinal.core.Book
import com.epinal.core.Hashes
import com.epinal.core.ReadingPositionCode
import com.epinal.reader.kotlin.data.Library
import com.epinal.reader.kotlin.databinding.ActivityMainBinding
import com.epinal.reader.kotlin.novels.NovelDownloadService
import com.epinal.reader.kotlin.novels.NovelsActivity
import com.epinal.reader.kotlin.passages.PassagesActivity
import com.epinal.reader.kotlin.reader.ReaderActivity
import com.epinal.reader.kotlin.settings.SettingsActivity
import com.epinal.reader.kotlin.update.BookUpdateReviewActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Bibliothèque : import, recherche, filtres, vues liste/cartes, reprise,
 * menu complet par livre (catégories, couverture, suite, export, transfert
 * de position, suppression) et accès aux écrans satellites.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val library: Library get() = (application as App).library
    private lateinit var adapter: BookAdapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var query: String = ""
    private var category: String? = null // null = toutes
    private val prefs by lazy { getSharedPreferences("library-ui", Context.MODE_PRIVATE) }

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importEpub(uri)
    }
    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importCover(uri)
    }
    private val createDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("application/epub+zip")) { uri ->
        if (uri != null) exportTarget?.let { exportBook(it, uri) }
    }

    private var exportTarget: Book? = null
    private var pendingSuiteBook: Book? = null
    private val pickSuite = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingSuiteBook?.let { book ->
            startActivity(
                Intent(this, BookUpdateReviewActivity::class.java)
                    .putExtra(BookUpdateReviewActivity.EXTRA_BOOK_ID, book.id)
                    .putExtra(BookUpdateReviewActivity.EXTRA_NEW_URI, uri.toString()),
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        adapter = BookAdapter(
            grid = prefs.getBoolean(KEY_GRID, false),
            onOpen = { book -> openBook(book) },
            onMenu = { book, anchor -> showBookMenu(book, anchor) },
        )
        binding.bookList.layoutManager = if (adapter.grid) GridLayoutManager(this, 3)
        else LinearLayoutManager(this)
        binding.bookList.adapter = adapter

        binding.searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                query = s?.toString() ?: ""
                refresh()
            }
        })

        binding.viewToggle.setOnClickListener {
            adapter.grid = !adapter.grid
            prefs.edit().putBoolean(KEY_GRID, adapter.grid).apply()
            binding.bookList.layoutManager = if (adapter.grid) GridLayoutManager(this, 3)
            else LinearLayoutManager(this)
            binding.viewToggle.text = if (adapter.grid) "☰" else "▦"
            adapter.notifyDataSetChanged()
        }
        binding.viewToggle.text = if (adapter.grid) "☰" else "▦"

        binding.importButton.setOnClickListener {
            openDocument.launch(arrayOf("application/epub+zip", "application/x-epub+zip", "*/*"))
        }
        binding.resumeButton.setOnClickListener { resumeReading() }
        binding.novelsButton.setOnClickListener { startActivity(Intent(this, NovelsActivity::class.java)) }
        binding.operationsButton.setOnClickListener {
            startActivity(Intent(this, com.epinal.reader.kotlin.novels.OperationsActivity::class.java))
        }
        binding.settingsButton.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val spinnerItems = mutableListOf(getString(R.string.toutes_les_categories))
        spinnerItems.addAll(library.categories)
        spinnerItems.add(getString(R.string.sans_categorie))
        val spinnerCategory = category
        binding.categorySpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, spinnerItems,
        )
        val selectedPos = when {
            spinnerCategory == null -> 0
            spinnerCategory == "" -> spinnerItems.size - 1
            else -> spinnerItems.indexOf(spinnerCategory).coerceAtLeast(0)
        }
        binding.categorySpinner.setSelection(selectedPos, false)
        binding.categorySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                category = when (position) {
                    0 -> null
                    spinnerItems.size - 1 -> ""
                    else -> library.categories.getOrNull(position - 1)
                }
                renderList()
            }
            override fun onNothingSelected(parent: AdapterView<*>) {}
        }
        renderList()
    }

    private fun renderList() {
        val books = library.filtered(query, category)
        adapter.submit(books)
        val count = books.size
        binding.counterLabel.text = getString(R.string.livres_compteur, count)
        binding.emptyLabel.visibility = when {
            library.books.isEmpty() -> View.VISIBLE.also { binding.emptyLabel.text = getString(R.string.bibliotheque_vide) }
            count == 0 -> View.VISIBLE.also { binding.emptyLabel.text = getString(R.string.aucun_livre) }
            else -> View.GONE
        }
    }

    private fun openBook(book: Book) {
        if (!book.downloaded || !library.file(book).isFile) {
            Toast.makeText(this, getString(R.string.telecharger_les_chapitres), Toast.LENGTH_LONG).show()
            return
        }
        prefs.edit().putString(KEY_LAST_BOOK, book.id).apply()
        startActivity(
            Intent(this, ReaderActivity::class.java)
                .putExtra(ReaderActivity.EXTRA_BOOK_ID, book.id),
        )
    }

    private fun resumeReading() {
        val lastId = prefs.getString(KEY_LAST_BOOK, null)
        val book = lastId?.let { library.byId(it) } ?: library.books.maxByOrNull { it.progress }
        if (book == null) {
            Toast.makeText(this, getString(R.string.bibliotheque_vide), Toast.LENGTH_SHORT).show()
            return
        }
        openBook(book)
    }

    // ---------- import / export ----------

    private fun importEpub(uri: Uri) {
        scope.launch {
            try {
                val book = withContext(Dispatchers.IO) { library.importFromUri(this@MainActivity, uri) }
                toast("« ${book.title} » importé.")
                refresh()
            } catch (e: Library.DuplicateBookException) {
                toast("Déjà dans la bibliothèque : « ${e.existing.title} »")
            } catch (e: Exception) {
                errorDialog(e.message ?: "Import impossible.")
            }
        }
    }

    private fun exportBook(book: Book, target: Uri) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { library.exportBook(this@MainActivity, book, target) }
                toast("Livre exporté.")
            } catch (e: Exception) {
                errorDialog(e.message ?: "Export impossible.")
            }
        }
    }

    // ---------- menu d’un livre ----------

    private fun showBookMenu(book: Book, anchor: View) {
        val items = mutableListOf(
            getString(R.string.ouvrir),
            getString(R.string.gerer_les_categories_du_livre),
            getString(R.string.choisir_couverture),
            getString(R.string.restaurer_couverture),
            getString(R.string.ajouter_la_suite),
            getString(R.string.exporter_le_livre),
            getString(R.string.transfert_position),
            getString(R.string.retablir_la_version_precedente),
            getString(R.string.supprimer_le_livre),
        )
        if (book.novelSlug != null && !book.downloaded) {
            items.add(1, getString(R.string.telecharger_les_chapitres))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(book.title)
            .setItems(items.toTypedArray()) { _, which ->
                handleBookAction(book, items[which])
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun handleBookAction(book: Book, action: String) {
        when (action) {
            getString(R.string.ouvrir) -> openBook(book)
            getString(R.string.telecharger_les_chapitres) -> {
                val slug = book.novelSlug ?: return
                NovelDownloadService.start(this, slug, book.id)
                toast(getString(R.string.telechargement_en_cours))
            }
            getString(R.string.gerer_les_categories_du_livre) -> showAssignCategories(book)
            getString(R.string.choisir_couverture) -> {
                pendingCoverBook = book
                pickImage.launch(arrayOf("image/png", "image/jpeg", "image/webp", "*/*"))
            }
            getString(R.string.restaurer_couverture) -> {
                library.restoreEpubCover(book); refresh()
            }
            getString(R.string.ajouter_la_suite) -> {
                pendingSuiteBook = book
                pickSuite.launch(arrayOf("application/epub+zip", "application/x-epub+zip", "*/*"))
            }
            getString(R.string.exporter_le_livre) -> {
                exportTarget = book
                createDocument.launch("${book.title}.epub")
            }
            getString(R.string.transfert_position) -> showTransferDialog(book)
            getString(R.string.retablir_la_version_precedente) -> {
                if (library.previousFile(book).isFile) {
                    startActivity(
                        Intent(this, BookUpdateReviewActivity::class.java)
                            .putExtra(BookUpdateReviewActivity.EXTRA_BOOK_ID, book.id)
                            .putExtra(BookUpdateReviewActivity.EXTRA_RESTORE, true)
                    )
                } else {
                    toast(getString(R.string.epub_precedent_manquant))
                }
            }
            getString(R.string.supprimer_le_livre) -> confirmDelete(book)
        }
    }

    private fun showAssignCategories(book: Book) {
        val all = library.categories.toTypedArray()
        if (all.isEmpty()) {
            toast(getString(R.string.nouvelle_categorie))
            return
        }
        val checked = BooleanArray(all.size) { all[it] in book.categories }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.gerer_les_categories_du_livre))
            .setMultiChoiceItems(all, checked) { _, which, isChecked ->
                val name = all[which]
                if (isChecked && name !in book.categories) book.categories.add(name)
                if (!isChecked) book.categories.remove(name)
            }
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                library.saveLibrary(); refresh()
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun confirmDelete(book: Book) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.supprimer_le_livre))
            .setMessage(getString(R.string.supprimer_confirmation))
            .setPositiveButton(getString(R.string.supprimer)) { _, _ ->
                library.removeBook(book); refresh()
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    // ---------- couverture personnalisée ----------

    private fun importCover(uri: Uri) {
        val book = pendingCoverBook ?: return
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { readScaledCover(uri) }
                withContext(Dispatchers.IO) { library.setCustomCover(book, bytes) }
                refresh()
            } catch (e: Exception) {
                errorDialog(e.message ?: "Image invalide.")
            }
        }
    }

    private var pendingCoverBook: Book? = null

    private fun readScaledCover(uri: Uri): ByteArray {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("Image illisible.")
        if (bytes.isEmpty() || bytes.size > 12 * 1024 * 1024) {
            throw IllegalArgumentException("L’image doit faire moins de 12 Mo.")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth.toLong() * bounds.outHeight > 20_000_000L ||
            bounds.outWidth > 10000 || bounds.outHeight > 10000
        ) {
            throw IllegalArgumentException("Image invalide ou trop grande.")
        }
        var sample = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w / 2 >= 1200 || h / 2 >= 1200) { w /= 2; h /= 2; sample *= 2 }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: throw IllegalArgumentException("Image illisible.")
        val out = ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, out)
        return out.toByteArray()
    }

    // ---------- transfert de position ----------

    private fun showTransferDialog(book: Book) {
        val items = arrayOf(getString(R.string.creer_un_code), getString(R.string.recevoir_un_code))
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.transfert_position))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> createPositionCode(book)
                    1 -> receivePositionCode(book)
                }
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun createPositionCode(book: Book) {
        val cfi = book.cfi
        if (cfi.isNullOrEmpty()) { toast(getString(R.string.pas_de_position)); return }
        scope.launch {
            try {
                val hash = withContext(Dispatchers.IO) { Hashes.sha256Hex(library.file(book)) }
                val code = ReadingPositionCode(hash, cfi, book.progress).encode()
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Épinal", code))
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(getString(R.string.creer_un_code))
                    .setMessage(code)
                    .setPositiveButton(getString(R.string.copier_le_code)) { _, _ ->
                        toast(getString(R.string.code_copie))
                    }
                    .setNegativeButton(getString(R.string.annuler), null)
                    .show()
            } catch (e: Exception) {
                errorDialog(e.message ?: "Code impossible.")
            }
        }
    }

    private fun receivePositionCode(book: Book) {
        val input = android.widget.EditText(this)
        input.hint = "EPINAL1.…"
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.recevoir_un_code))
            .setView(input)
            .setPositiveButton(getString(R.string.coller_et_appliquer)) { _, _ ->
                scope.launch {
                    try {
                        val code = ReadingPositionCode.decode(input.text.toString())
                        val hash = withContext(Dispatchers.IO) { Hashes.sha256Hex(library.file(book)) }
                        ReadingPositionCode.verify(code, hash)
                        withContext(Dispatchers.IO) {
                            library.updatePosition(book, code.cfi, code.progress)
                        }
                        toast(getString(R.string.position_recue))
                        refresh()
                    } catch (e: Exception) {
                        errorDialog(e.message ?: "Code invalide.")
                    }
                }
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    // ---------- divers ----------

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun errorDialog(message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.erreur))
            .setMessage(message)
            .setPositiveButton(getString(R.string.ok), null)
            .show()
    }

    companion object {
        private const val KEY_GRID = "grid"
        private const val KEY_LAST_BOOK = "lastBook"
    }
}
