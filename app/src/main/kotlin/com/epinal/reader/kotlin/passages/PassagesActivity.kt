package com.epinal.reader.kotlin.passages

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
import com.epinal.core.Bookmark
import com.epinal.core.Highlight
import com.epinal.core.Note
import com.epinal.reader.kotlin.App
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivityPassagesBinding
import com.epinal.reader.kotlin.reader.ReaderActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * « Passages et notes » : signets, surlignages et notes du livre courant,
 * consultables, supprimables, et rouvrables à leur position.
 */
class PassagesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPassagesBinding
    private val library get() = (application as App).library
    private var bookId: String = ""
    private var tab: Int = TAB_BOOKMARKS
    private lateinit var adapter: PassageAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityPassagesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        bookId = intent.getStringExtra(EXTRA_BOOK_ID) ?: ""
        tab = intent.getIntExtra(EXTRA_TAB, TAB_BOOKMARKS)

        binding.tabs.addTab(binding.tabs.newTab().setText(getString(R.string.signets)))
        binding.tabs.addTab(binding.tabs.newTab().setText(getString(R.string.surlignages)))
        binding.tabs.addTab(binding.tabs.newTab().setText(getString(R.string.notes)))
        binding.tabs.selectTab(binding.tabs.getTabAt(tab))
        binding.tabs.addOnTabSelectedListener(object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: com.google.android.material.tabs.TabLayout.Tab?) { tab = t?.position ?: 0; render() }
            override fun onTabUnselected(t: com.google.android.material.tabs.TabLayout.Tab?) {}
            override fun onTabReselected(t: com.google.android.material.tabs.TabLayout.Tab?) {}
        })

        adapter = PassageAdapter(
            onOpen = { cfi ->
                startActivity(
                    Intent(this, ReaderActivity::class.java)
                        .putExtra(ReaderActivity.EXTRA_BOOK_ID, bookId)
                        .putExtra(ReaderActivity.EXTRA_CFI, cfi),
                )
            },
            onDelete = { position -> confirmDelete(position) },
        )
        binding.passageList.layoutManager = LinearLayoutManager(this)
        binding.passageList.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val annotations = library.loadAnnotations(bookId)
        val rows = when (tab) {
            TAB_BOOKMARKS -> annotations.bookmarks.map {
                Row(getString(R.string.signets), it.label, it.cfi, it.cfi)
            }
            TAB_HIGHLIGHTS -> annotations.highlights.map {
                Row(getString(R.string.surligner_la_selection), it.text, "", it.cfi)
            }
            else -> annotations.notes.map {
                Row(getString(R.string.ajouter_une_note), it.text, "", it.cfi)
            }
        }
        adapter.submit(rows)
        binding.emptyLabel.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        binding.emptyLabel.setText(
            if (tab == TAB_BOOKMARKS) R.string.aucun_signet else R.string.aucun_passage,
        )
    }

    private fun confirmDelete(position: Int) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.supprimer))
            .setPositiveButton(getString(R.string.supprimer)) { _, _ ->
                val annotations = library.loadAnnotations(bookId)
                when (tab) {
                    TAB_BOOKMARKS -> if (position in annotations.bookmarks.indices) annotations.bookmarks.removeAt(position)
                    TAB_HIGHLIGHTS -> if (position in annotations.highlights.indices) annotations.highlights.removeAt(position)
                    else -> if (position in annotations.notes.indices) annotations.notes.removeAt(position)
                }
                library.saveAnnotations(bookId, annotations)
                render()
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    data class Row(val kind: String, val content: String, val meta: String, val cfi: String)

    class PassageAdapter(
        private val onOpen: (String) -> Unit,
        private val onDelete: (Int) -> Unit,
    ) : RecyclerView.Adapter<PassageAdapter.Holder>() {
        private val rows = mutableListOf<Row>()
        fun submit(newRows: List<Row>) {
            rows.clear(); rows.addAll(newRows); notifyDataSetChanged()
        }
        override fun getItemCount() = rows.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_passage, parent, false))
        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(rows[position], position)

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            private val kind: TextView = view.findViewById(R.id.kindLabel)
            private val content: TextView = view.findViewById(R.id.contentLabel)
            private val meta: TextView = view.findViewById(R.id.metaLabel)
            private val delete: TextView = view.findViewById(R.id.deleteButton)
            fun bind(row: Row, position: Int) {
                kind.text = row.kind
                content.text = row.content
                meta.text = row.meta
                itemView.setOnClickListener { onOpen(row.cfi) }
                delete.setOnClickListener { onDelete(position) }
            }
        }
    }

    companion object {
        const val EXTRA_BOOK_ID = "bookId"
        const val EXTRA_TAB = "tab"
        const val TAB_BOOKMARKS = 0
        const val TAB_HIGHLIGHTS = 1
        const val TAB_NOTES = 2
    }
}
