package com.epinal.reader.kotlin.settings

import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.epinal.reader.kotlin.App
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivityCategoriesBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Gestion des catégories : créer, renommer, supprimer (jamais les livres). */
class CategoriesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCategoriesBinding
    private val library get() = (application as App).library
    private lateinit var adapter: CategoryAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityCategoriesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = CategoryAdapter(
            onRename = { position -> renameCategory(position) },
            onDelete = { position -> deleteCategory(position) },
        )
        binding.categoryList.layoutManager = LinearLayoutManager(this)
        binding.categoryList.adapter = adapter
        binding.addButton.setOnClickListener { addCategory() }
        render()
    }

    private fun render() {
        adapter.submit(library.categories.toList())
        binding.emptyLabel.visibility = if (library.categories.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun addCategory() {
        val input = EditText(this).apply {
            hint = getString(R.string.nom_de_la_categorie)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.nouvelle_categorie))
            .setView(input)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty() && name !in library.categories) {
                    library.categories.add(name)
                    library.saveCategories()
                    render()
                }
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun renameCategory(position: Int) {
        val current = library.categories.getOrNull(position) ?: return
        val input = EditText(this).apply { setText(current); inputType = InputType.TYPE_CLASS_TEXT }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.renommer))
            .setView(input)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty() || (name != current && name in library.categories)) return@setPositiveButton
                library.categories[position] = name
                library.books.forEach { book ->
                    val idx = book.categories.indexOf(current)
                    if (idx >= 0) book.categories[idx] = name
                }
                library.saveCategories()
                library.saveLibrary()
                render()
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun deleteCategory(position: Int) {
        val current = library.categories.getOrNull(position) ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.supprimer))
            .setMessage(current)
            .setPositiveButton(getString(R.string.supprimer)) { _, _ ->
                library.categories.removeAt(position)
                library.saveCategories()
                render()
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    class CategoryAdapter(
        private val onRename: (Int) -> Unit,
        private val onDelete: (Int) -> Unit,
    ) : RecyclerView.Adapter<CategoryAdapter.Holder>() {
        private val items = mutableListOf<String>()
        fun submit(newItems: List<String>) {
            items.clear(); items.addAll(newItems); notifyDataSetChanged()
        }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(android.R.layout.simple_list_item_1, parent, false))
        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position], position)

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            private val label: TextView = view.findViewById(android.R.id.text1)
            fun bind(name: String, position: Int) {
                label.text = name
                itemView.setOnLongClickListener {
                    val items = arrayOf(
                        itemView.context.getString(R.string.renommer),
                        itemView.context.getString(R.string.supprimer),
                    )
                    MaterialAlertDialogBuilder(itemView.context)
                        .setTitle(name)
                        .setItems(items) { _, which ->
                            when (which) { 0 -> onRename(position); 1 -> onDelete(position) }
                        }
                        .setNegativeButton(itemView.context.getString(R.string.annuler), null)
                        .show()
                    true
                }
            }
        }
    }
}
