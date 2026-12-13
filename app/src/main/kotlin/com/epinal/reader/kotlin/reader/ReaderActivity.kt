package com.epinal.reader.kotlin.reader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.epinal.core.Bookmark
import com.epinal.core.Highlight
import com.epinal.core.Note
import com.epinal.reader.kotlin.App
import com.epinal.reader.kotlin.R
import com.epinal.reader.kotlin.databinding.ActivityReaderBinding
import com.epinal.reader.kotlin.epub.EpubServer
import com.epinal.reader.kotlin.passages.PassagesActivity
import com.epinal.reader.kotlin.settings.SettingsActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Écran de lecture : WebView + glue epub.js, signets, surlignages, notes,
 * recherche, sommaire, modes de lecture, taille/thème, lecture vocale.
 */
class ReaderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReaderBinding
    private lateinit var server: EpubServer
    private val library get() = (application as App).library
    private var bookId: String = ""
    private var overrideCfi: String? = null
    private var lastSelection: Pair<String, String>? = null // text to cfi
    private var currentProgress: Double = 0.0
    private var currentCfi: String? = null
    private var positionsSavedAt: Long = 0
    private var tts: TextToSpeech? = null
    private var ttsReading = false
    private var pendingHighlightCfis: List<String> = emptyList()
    private var readerReady = false

    private val prefs by lazy { getSharedPreferences("reader", Context.MODE_PRIVATE) }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)

        bookId = intent.getStringExtra(EXTRA_BOOK_ID) ?: ""
        overrideCfi = intent.getStringExtra(EXTRA_CFI)
        val book = library.byId(bookId)
        if (book == null || !library.file(book).isFile) {
            finish(); return
        }
        pendingHighlightCfis = library.loadAnnotations(bookId).highlights.map { it.cfi }

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = book.title
        binding.toolbar.setNavigationOnClickListener { finish() }

        server = EpubServer(this, library.file(book))
        server.start()

        binding.webview.settings.javaScriptEnabled = true
        binding.webview.settings.domStorageEnabled = true
        binding.webview.settings.mediaPlaybackRequiresUserGesture = true
        binding.webview.webViewClient = WebViewClient()
        binding.webview.addJavascriptInterface(Bridge(), "AndroidBridge")

        val initial = overrideCfi ?: book.cfi
        val cfg = JSONObject()
            .put("mode", prefs.getString(KEY_MODE, "ltr"))
            .put("theme", prefs.getString(KEY_THEME, themeFromApp()))
            .put("fontSize", prefs.getInt(KEY_FONT, 18))
            .put("initialCfi", initial ?: JSONObject.NULL)
            .put("highlights", JSONArray(pendingHighlightCfis))
        binding.webview.loadUrl("${server.baseUrl()}/reader.html")
        binding.webview.postDelayed({
            binding.webview.evaluateJavascript("Reader.init(${cfg.toString()});", null)
        }, 400)

        setupBottomBar()
        setupGestures()
        initTts()
    }

    private fun themeFromApp(): String = when (prefs.getString(KEY_THEME, "light")) {
        else -> prefs.getString(KEY_THEME, "light")!!
    }

    // ---------- barre de progression ----------

    private fun setupBottomBar() {
        binding.progressSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) js("Reader.seek(${progress / 100.0});")
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        binding.bookmarkButton.setOnClickListener { toggleBookmark() }
    }

    private fun toggleBookmark() {
        val cfi = currentCfi ?: return
        val annotations = library.loadAnnotations(bookId)
        val existing = annotations.bookmarks.find { it.cfi == cfi }
        if (existing != null) {
            annotations.bookmarks.remove(existing)
            toast(getString(R.string.signets))
        } else {
            val label = "${(currentProgress * 100).toInt()} %"
            annotations.bookmarks.add(Bookmark(cfi, label, currentProgress))
            toast(getString(R.string.signet_pose))
        }
        library.saveAnnotations(bookId, annotations)
    }

    // ---------- gestes (mode Vertical : glissement haut/bas) ----------

    private fun setupGestures() {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (prefs.getString(KEY_MODE, "ltr") != "vertical") return false
                if (e1 == null) return false
                val dy = e2.y - e1.y
                if (Math.abs(dy) < 120 || Math.abs(velocityY) < 300) return false
                if (dy < 0) js("Reader.next();") else js("Reader.prev();")
                return true
            }
        })
        binding.webview.setOnTouchListener { v, event ->
            detector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) v.performClick()
            false
        }
    }

    // ---------- pont JavaScript ----------

    inner class Bridge {
        @JavascriptInterface
        fun onPosition(cfi: String, progress: Double) {
            runOnUiThread {
                currentCfi = cfi
                currentProgress = progress
                binding.progressSeek.progress = (progress * 100).toInt()
                binding.progressLabel.text = "${(progress * 100).toInt()} %"
                val now = System.currentTimeMillis()
                if (now - positionsSavedAt > 1500) {
                    positionsSavedAt = now
                    library.byId(bookId)?.let { library.updatePosition(it, cfi, progress) }
                }
                if (ttsReading) speakVisiblePage()
            }
        }

        @JavascriptInterface
        fun onSelection(text: String, cfi: String) {
            runOnUiThread {
                if (text.isBlank()) return@runOnUiThread
                lastSelection = text to cfi
                showSelectionMenu(text)
            }
        }

        @JavascriptInterface
        fun onSearchResults(json: String) {
            runOnUiThread { showSearchResults(json) }
        }

        @JavascriptInterface
        fun onToc(json: String) {
            runOnUiThread { showToc(json) }
        }

        @JavascriptInterface
        fun onReady() {
            runOnUiThread { readerReady = true }
        }

        @JavascriptInterface
        fun onVisibleText(text: String) {
            runOnUiThread {
                if (ttsReading && text.isNotBlank()) {
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "epinal-page")
                }
            }
        }

        @JavascriptInterface
        fun onError(message: String) {
            runOnUiThread { android.util.Log.w("EpinalReader", "JS: $message") }
        }
    }

    // ---------- menu de sélection (surligner / note / copier) ----------

    private fun showSelectionMenu(text: String) {
        val items = arrayOf(
            getString(R.string.surligner_la_selection),
            getString(R.string.ajouter_une_note),
            getString(R.string.copier_la_selection),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(text.take(80))
            .setItems(items) { _, which ->
                val (selText, selCfi) = lastSelection ?: return@setItems
                when (which) {
                    0 -> {
                        val annotations = library.loadAnnotations(bookId)
                        if (annotations.highlights.none { it.cfi == selCfi }) {
                            annotations.highlights.add(Highlight(selCfi, selText))
                            library.saveAnnotations(bookId, annotations)
                        }
                        js("Reader.addHighlight(${JSONObject.quote(selCfi)});")
                    }
                    1 -> showNoteDialog(selText, selCfi)
                    2 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Épinal", selText))
                    }
                }
            }
            .show()
    }

    private fun showNoteDialog(text: String, cfi: String) {
        val input = android.widget.EditText(this)
        input.hint = getString(R.string.note_placeholder)
        input.setText("")
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.ajouter_une_note))
            .setView(input)
            .setPositiveButton(getString(R.string.enregistrer)) { _, _ ->
                val annotations = library.loadAnnotations(bookId)
                val note = Note(cfi, input.text.toString())
                if (note.text.isNotBlank()) annotations.notes.add(note)
                if (annotations.highlights.none { it.cfi == cfi }) {
                    annotations.highlights.add(Highlight(cfi, text))
                }
                library.saveAnnotations(bookId, annotations)
                js("Reader.addHighlight(${JSONObject.quote(cfi)});")
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    // ---------- sommaire ----------

    private fun showToc(json: String) {
        val array = try { JSONArray(json) } catch (_: Exception) { JSONArray() }
        val labels = mutableListOf<String>()
        val hrefs = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val label = o.optString("label").ifBlank { o.optString("href") }
            labels.add(label)
            hrefs.add(o.optString("href"))
        }
        if (labels.isEmpty()) { toast(getString(R.string.aucun_resultat)); return }
        val search = android.widget.EditText(this)
        search.hint = getString(R.string.rechercher_dans_le_livre)
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(search)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.sommaire))
            .setView(container)
            .setItems(labels.toTypedArray()) { _, which ->
                js("Reader.display(${JSONObject.quote(hrefs[which])});")
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .create()
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString()?.trim()?.lowercase(Locale.FRANCE) ?: return
                val filteredLabels = labels.filter { it.lowercase(Locale.FRANCE).contains(q) }
                val filteredHrefs = labels.indices.filter { labels[it].lowercase(Locale.FRANCE).contains(q) }
                    .map { hrefs[it] }
                dialog.listView?.adapter?.let { adapter ->
                    // Recrée la liste filtrée : approach simple, réassignation.
                }
                // Solution simple : reconstruire via setItems n'est pas possible
                // après création ; on filtre en remplaçant les éléments visibles.
                android.widget.ArrayAdapter(
                    this@ReaderActivity,
                    android.R.layout.simple_list_item_1,
                    filteredLabels,
                ).let { adapter ->
                    dialog.listView?.adapter = adapter
                    dialog.listView?.setOnItemClickListener { _, _, position, _ ->
                        js("Reader.display(${JSONObject.quote(filteredHrefs[position])});")
                        dialog.dismiss()
                    }
                }
            }
        })
        dialog.show()
    }

    // ---------- recherche dans le livre ----------

    private fun showSearchDialog() {
        val input = android.widget.EditText(this)
        input.hint = getString(R.string.rechercher_dans_le_livre)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.rechercher_dans_le_livre))
            .setView(input)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) js("Reader.search(${JSONObject.quote(q)});")
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun showSearchResults(json: String) {
        val array = try { JSONArray(json) } catch (_: Exception) { JSONArray() }
        if (array.length() == 0) { toast(getString(R.string.aucun_resultat)); return }
        val labels = mutableListOf<String>()
        val cfis = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            labels.add(o.optString("excerpt").ifBlank { "…" }.take(120))
            cfis.add(o.optString("cfi"))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.rechercher_dans_le_livre))
            .setItems(labels.toTypedArray()) { _, which ->
                js("Reader.display(${JSONObject.quote(cfis[which])});")
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    // ---------- modes, confort, outils ----------

    private fun showReadingModeDialog() {
        val modes = listOf("ltr", "rtl", "vertical", "longstrip", "animated")
        val labels = listOf(
            getString(R.string.mode_ltr), getString(R.string.mode_rtl),
            getString(R.string.mode_vertical), getString(R.string.mode_long_strip),
            getString(R.string.mode_livre_anime),
        )
        val current = prefs.getString(KEY_MODE, "ltr") ?: "ltr"
        val checked = modes.indexOf(current).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.mode_de_lecture))
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                val mode = modes[which]
                prefs.edit().putString(KEY_MODE, mode).apply()
                js("Reader.setMode(${JSONObject.quote(mode)});")
                dialog.dismiss()
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun showComfortDialog() {
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val seek = SeekBar(this).apply { max = 28 - 14; progress = (prefs.getInt(KEY_FONT, 18) - 14) }
        val labels = arrayOf("Clair", "Sépia", "Sombre", "Confort")
        val keys = arrayOf("light", "sepia", "dark", "comfort")
        val currentTheme = prefs.getString(KEY_THEME, "light") ?: "light"
        val themeGroup = android.widget.RadioGroup(this)
        keys.forEachIndexed { i, key ->
            val rb = android.widget.RadioButton(this)
            rb.text = labels[i]
            rb.id = i + 1000
            themeGroup.addView(rb)
            if (key == currentTheme) rb.isChecked = true
        }
        layout.addView(android.widget.TextView(this).apply { text = getString(R.string.taille_du_texte) })
        layout.addView(seek)
        layout.addView(android.widget.TextView(this).apply { text = getString(R.string.apparence); setPadding(0, 16, 0, 0) })
        layout.addView(themeGroup)
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.confort_de_lecture))
            .setView(layout)
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                val size = seek.progress + 14
                prefs.edit().putInt(KEY_FONT, size).apply()
                js("Reader.setFontSize($size);")
                val checkedId = themeGroup.checkedRadioButtonId
                if (checkedId != -1) {
                    val key = keys[checkedId - 1000]
                    prefs.edit().putString(KEY_THEME, key).apply()
                    js("Reader.setTheme(${JSONObject.quote(key)});")
                }
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun showToolsMenu() {
        val items = arrayOf(
            getString(R.string.rechercher_dans_le_livre),
            getString(R.string.signets),
            getString(R.string.passages_et_notes),
            getString(R.string.mode_de_lecture),
            getString(R.string.lecture_vocale),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.outils_de_lecture))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showSearchDialog()
                    1 -> openPassages(PassagesActivity.TAB_BOOKMARKS)
                    2 -> openPassages(PassagesActivity.TAB_HIGHLIGHTS)
                    3 -> showReadingModeDialog()
                    4 -> toggleTts()
                }
            }
            .setNegativeButton(getString(R.string.annuler), null)
            .show()
    }

    private fun openPassages(tab: Int) {
        startActivity(
            Intent(this, PassagesActivity::class.java)
                .putExtra(PassagesActivity.EXTRA_BOOK_ID, bookId)
                .putExtra(PassagesActivity.EXTRA_TAB, tab),
        )
    }

    // ---------- lecture vocale ----------

    private fun initTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.FRENCH
                tts?.setSpeechRate(0.5f)
            }
        }
    }

    private fun toggleTts() {
        ttsReading = !ttsReading
        if (ttsReading) {
            speakVisiblePage()
            toast(getString(R.string.lecture_vocale))
        } else {
            tts?.stop()
        }
    }

    private fun speakVisiblePage() {
        js("Reader.getVisibleText();")
    }

    // ---------- actions du menu haut ----------

    fun onToolsClick(@Suppress("UNUSED_PARAMETER") view: View) = showToolsMenu()

    fun onTocClick(@Suppress("UNUSED_PARAMETER") view: View) = js("Reader.toc();")

    fun onComfortClick(@Suppress("UNUSED_PARAMETER") view: View) = showComfortDialog()

    // ---------- divers ----------

    private fun js(script: String) {
        binding.webview.post { binding.webview.evaluateJavascript(script, null) }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        super.onPause()
        currentCfi?.let { cfi -> library.byId(bookId)?.let { library.updatePosition(it, cfi, currentProgress) } }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        runCatching { binding.webview.destroy() }
        server.stop()
        super.onDestroy()
    }

    override fun onBackPressed() {
        currentCfi?.let { cfi -> library.byId(bookId)?.let { library.updatePosition(it, cfi, currentProgress) } }
        super.onBackPressed()
    }

    companion object {
        const val EXTRA_BOOK_ID = "bookId"
        const val EXTRA_CFI = "cfi"
        private const val KEY_MODE = "mode"
        private const val KEY_THEME = "theme"
        private const val KEY_FONT = "font"
    }
}
