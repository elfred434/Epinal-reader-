package com.epinal.reader.kotlin.update

import android.net.Uri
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
import com.epinal.core.Book
import com.epinal.core.BookDiff
import com.epinal.core.EntryChange
import com.epinal.core.EntryChoice
import com.epinal.reader.kotlin.App
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivityBookUpdateBinding
import com.epinal.reader.kotlin.databinding.ItemChangeBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Revue « Ajouter la suite » / « Vérifier la suite » / « Rétablir la version
 * précédente » : liste des différences avec extraits, choix Garder ou
 * Remplacer par section, application atomique et sauvegarde de l'ancienne
 * version.
 */
class BookUpdateReviewActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBookUpdateBinding
    private val library get() = (application as App).library
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var bookId: String = ""
    private var restoreMode = false
    private var oldBytes: ByteArray = ByteArray(0)
    private var newBytes: ByteArray? = null
    private val choices = mutableMapOf<String, EntryChoice>()
    private lateinit var adapter: ChangeAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityBookUpdateBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        bookId = intent.getStringExtra(EXTRA_BOOK_ID) ?: ""
        restoreMode = intent.getBooleanExtra(EXTRA_RESTORE, false)
        val newUri = intent.getStringExtra(EXTRA_NEW_URI)?.let(Uri::parse)

        val book = library.byId(bookId)
        if (book == null) { finish(); return }

        adapter = ChangeAdapter { change, takeNew ->
            if (change.status == EntryChange.Status.MODIFIED || change.status == EntryChange.Status.REMOVED) {
                choices[change.path] = if (takeNew) EntryChoice.TAKE_NEW else EntryChoice.KEEP_OLD
            }
        }
        binding.changeList.layoutManager = LinearLayoutManager(this)
        binding.changeList.adapter = adapter

        if (restoreMode) {
            binding.applyButton.setText(R.string.restaurer_precedente)
            binding.instructions.visibility = View.GONE
            startRestore(book)
        } else {
            binding.applyButton.setText(R.string.appliquer_les_choix)
            binding.instructions.setText(R.string.etablir_la_comparaison)
            startCompare(book, newUri)
        }
        binding.applyButton.setOnClickListener { applyChoices(book) }
    }

    private fun startCompare(book: Book, newUri: Uri?) {
        if (newUri == null) { finish(); return }
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val old = library.file(book).readBytes()
                    val fresh = contentResolver.openInputStream(newUri)?.use { it.readBytes() }
                        ?: throw IllegalArgumentException("Nouveau fichier illisible.")
                    val plan = BookDiff.plan(old, fresh)
                    Triple(old, fresh, plan)
                }
                oldBytes = result.first
                newBytes = result.second
                adapter.submit(result.third.changes)
                // Toutes les différences commencent sur « Remplacer par le nouveau ».
                result.third.pending.forEach { choices[it.path] = EntryChoice.TAKE_NEW }
                if (result.third.pending.isEmpty()) {
                    Toast.makeText(this@BookUpdateReviewActivity, R.string.aucune_difference, Toast.LENGTH_LONG).show()
                    binding.applyButton.isEnabled = false
                }
            } catch (e: Exception) {
                errorAndFinish(e.message)
            }
        }
    }

    private fun startRestore(book: Book) {
        val prev = library.previousFile(book)
        if (!prev.isFile) {
            Toast.makeText(this, R.string.epub_precedent_manquant, Toast.LENGTH_LONG).show()
            finish(); return
        }
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val old = library.file(book).readBytes()
                    val previous = prev.readBytes()
                    val plan = BookDiff.plan(previous, old)
                    Triple(previous, old, plan)
                }
                // Restaurer : l'ancienne version devient la nouvelle (inversion des choix).
                oldBytes = result.first
                newBytes = result.second
                val inverted = result.third.changes.map { change ->
                    if (change.status == EntryChange.Status.MODIFIED)
                        change.copy(status = EntryChange.Status.MODIFIED)
                    else change
                }
                adapter.submit(inverted)
                inverted.filter { it.status == EntryChange.Status.MODIFIED || it.status == EntryChange.Status.REMOVED }
                    .forEach { choices[it.path] = EntryChoice.KEEP_OLD }
            } catch (e: Exception) {
                errorAndFinish(e.message)
            }
        }
    }

    private fun applyChoices(book: Book) {
        val fresh = newBytes
        if (fresh == null || oldBytes.isEmpty()) { finish(); return }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (restoreMode) {
                        // Le fichier courant (contenu « ancienne version » déjà lu comme newBytes)
                        // devient la version précédente ; on réécrit le fichier courant
                        // avec oldBytes (l'original avant restauration).
                        val current = library.file(book).readBytes()
                        val position = readPositionSnapshot(book)
                        library.previousFile(book).writeBytes(current)
                        writePositionSnapshot(book)
                        library.file(book).writeBytes(oldBytes)
                        position?.let { library.updatePosition(book, it.first, it.second) }
                    } else {
                        // Sauvegarde de la version actuelle, puis application des choix.
                        val current = library.file(book).readBytes()
                        library.previousFile(book).writeBytes(current)
                        writePositionSnapshot(book)
                        val merged = BookDiff.apply(oldBytes, fresh, choices)
                        library.file(book).writeBytes(merged)
                    }
                }
                Toast.makeText(
                    this@BookUpdateReviewActivity,
                    if (restoreMode) R.string.restauration_faite else R.string.suite_appliquee,
                    Toast.LENGTH_LONG,
                ).show()
                finish()
            } catch (e: Exception) {
                errorAndFinish(e.message)
            }
        }
    }

    private fun writePositionSnapshot(book: Book) {
        val json = JSONObject()
            .put("cfi", book.cfi ?: "")
            .put("progress", book.progress)
        getSharedPreferences("positions", MODE_PRIVATE)
            .edit()
            .putString(book.id, json.toString())
            .apply()
    }

    private fun readPositionSnapshot(book: Book): Pair<String, Double>? {
        val raw = getSharedPreferences("positions", MODE_PRIVATE).getString(book.id, null) ?: return null
        return try {
            val o = JSONObject(raw)
            val cfi = o.optString("cfi")
            val progress = o.optDouble("progress", 0.0)
            if (cfi.isEmpty()) null else cfi to progress
        } catch (_: Exception) {
            null
        }
    }

    private fun errorAndFinish(message: String?) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.erreur)
            .setMessage(message ?: "Comparaison impossible.")
            .setPositiveButton(R.string.ok) { _, _ -> finish() }
            .show()
    }

    class ChangeAdapter(
        private val onChoice: (EntryChange, Boolean) -> Unit,
    ) : RecyclerView.Adapter<ChangeAdapter.Holder>() {
        private val items = mutableListOf<EntryChange>()
        private val takeNew = mutableMapOf<String, Boolean>()

        fun submit(newItems: List<EntryChange>) {
            items.clear(); items.addAll(newItems)
            items.forEach { if (it.status != EntryChange.Status.UNCHANGED) takeNew[it.path] = true }
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(ItemChangeBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

        inner class Holder(private val vb: ItemChangeBinding) : RecyclerView.ViewHolder(vb.root) {
            fun bind(change: EntryChange) {
                val context = vb.root.context
                vb.pathLabel.text = if (change.isSection) {
                    context.getString(R.string.section) + " · " + (change.sectionId ?: change.path)
                } else {
                    context.getString(R.string.ressource) + " · " + change.path.substringAfterLast('/')
                }
                vb.statusLabel.text = when (change.status) {
                    EntryChange.Status.UNCHANGED -> ""
                    EntryChange.Status.MODIFIED -> context.getString(R.string.modifiee)
                    EntryChange.Status.ADDED -> context.getString(R.string.ajoutee)
                    EntryChange.Status.REMOVED -> context.getString(R.string.retiree)
                }
                val excerpt = change.excerpt
                vb.oldExcerpt.text = excerpt?.oldText?.take(300) ?: ""
                vb.newExcerpt.text = excerpt?.newText?.take(300) ?: ""
                val pending = change.status == EntryChange.Status.MODIFIED ||
                    change.status == EntryChange.Status.REMOVED
                if (pending) {
                    val isTakeNew = takeNew[change.path] != false
                    vb.choiceButton.visibility = View.VISIBLE
                    vb.choiceButton.text = context.getString(
                        if (isTakeNew) R.string.prendre_le_nouveau else R.string.garder_l_ancien,
                    )
                    vb.choiceButton.setOnClickListener {
                        val newValue = !(takeNew[change.path] != false)
                        takeNew[change.path] = newValue
                        vb.choiceButton.text = context.getString(
                            if (newValue) R.string.prendre_le_nouveau else R.string.garder_l_ancien,
                        )
                        onChoice(change, newValue)
                    }
                    onChoice(change, isTakeNew)
                } else {
                    vb.choiceButton.visibility = View.GONE
                }
            }
        }
    }

    companion object {
        const val EXTRA_BOOK_ID = "bookId"
        const val EXTRA_NEW_URI = "newUri"
        const val EXTRA_RESTORE = "restore"
    }
}
