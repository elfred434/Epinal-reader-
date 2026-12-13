package com.epinal.reader.kotlin

import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.epinal.core.Book
import java.io.File
import java.util.Locale

/** Adaptateur bibliothèque : vues liste et cartes, couverture, statut, menu. */
class BookAdapter(
    var grid: Boolean,
    private val onOpen: (Book) -> Unit,
    private val onMenu: (Book, View) -> Unit,
) : RecyclerView.Adapter<BookAdapter.Holder>() {

    private val items = mutableListOf<Book>()

    fun submit(books: List<Book>) {
        items.clear()
        items.addAll(books)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int = if (grid) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val layout = if (viewType == 1) R.layout.item_book_grid else R.layout.item_book_list
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    inner class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cover: ImageView = itemView.findViewById(R.id.coverView)
        private val title: TextView = itemView.findViewById(R.id.titleView)
        private val author: TextView = itemView.findViewById(R.id.authorView)
        private val status: TextView = itemView.findViewById(R.id.statusView)
        private val menu: TextView? = itemView.findViewById(R.id.menuButton)

        fun bind(book: Book) {
            title.text = book.title.ifBlank { itemView.context.getString(R.string.titre_inconnu) }
            author.text = book.author
            status.text = when {
                !book.downloaded -> itemView.context.getString(R.string.telecharger_les_chapitres)
                book.progress > 0.001 -> "${(book.progress * 100).toInt()} %"
                else -> ""
            }
            loadCover(book)
            itemView.setOnClickListener { onOpen(book) }
            menu?.setOnClickListener { onMenu(book, it) }
            if (grid) itemView.setOnLongClickListener { onMenu(book, it); true }
        }

        private fun loadCover(book: Book) {
            val file = File(itemView.context.filesDir, "library/books/${book.id}.jpg")
            if (book.hasCover && file.isFile) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 512) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                cover.setImageBitmap(BitmapFactory.decodeFile(file.absolutePath, opts))
            } else {
                cover.setImageDrawable(null)
                cover.setBackgroundColor(0xFFE0E0E0.toInt())
            }
        }
    }

    companion object {
        fun statusFor(book: Book): String = when {
            !book.downloaded -> "chapitres non téléchargés"
            book.progress > 0.001 -> "${(book.progress * 100).toInt()} %"
            else -> ""
        }
    }
}
