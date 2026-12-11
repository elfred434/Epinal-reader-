package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.util.LruCache
import android.widget.ImageView
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.epinal.core.BookExportName
import com.epinal.core.EditionStore
import com.epinal.core.NovelText
import com.epinal.core.ReadingPositionCode
import com.epinal.core.LegacyBook
import com.epinal.core.LegacyLibrary
import com.epinal.core.LegacyImportedIndex
import com.epinal.core.LegacyCoverStore
import com.epinal.core.ImportedLegacyEntry
import com.epinal.core.NativeBook
import com.epinal.core.NativeLibrary
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Isolated development app. It does not access another app's private storage. */
class MainActivity :ThemedActivity() {
    private val library by lazy { NativeLibrary(File(filesDir, "native-library")) }
    private val io = Executors.newSingleThreadExecutor()
    private var query = ""
    private var content: LinearLayout? = null
    private var busy = false
    private var legacyCopies:List<ImportedLegacyEntry> = emptyList()
    private var legacyProblem:String? = null
    private var legacyScan=0
    private var exportId:String? = null
    private var exportLegacy=false
    private var exportText=false
    private var coverPickId:String?=null
    private var coverPickLegacy=false
    private var automaticStatus:String?=null
    private val covers=object:LruCache<String,Bitmap>(4*1024*1024) {
        override fun sizeOf(key:String,value:Bitmap)=value.byteCount
    }
    companion object { private const val PICK_BOOK = 7101;private const val EXPORT_BOOK=7102;private const val PICK_COVER=7103 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportId=savedInstanceState?.getString("exportId");exportLegacy=savedInstanceState?.getBoolean("exportLegacy") ?: false;exportText=savedInstanceState?.getBoolean("exportText") ?: false
        showLibrary()
        prepareFlutterCopies()
    }
    private fun prepareFlutterCopies() {
        if(!AutomaticFlutterMigration.needsMigration(this)) return
        automaticStatus="Préparation des copies Flutter : conservez l’application ouverte…";renderBooks()
        io.execute {
            val result=try {
                val outcome=AutomaticFlutterMigration.run(applicationContext)
                if(outcome==null) null else "Copies Flutter préparées : ${outcome.imported} ; en attente : ${outcome.pending} ; à vérifier : ${outcome.problems}."
            } catch(e:Exception) {"Préparation automatique interrompue : ${e.message}. Données originales conservées ; ouvrez Préparer la migration Flutter pour réessayer."}
            runOnUiThread {
                if(!isFinishing && !isDestroyed) {
                    automaticStatus=result
                    showLibrary();refreshLegacyCopies()
                }
            }
        }
    }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putString("exportId",exportId);outState.putBoolean("exportLegacy",exportLegacy);outState.putBoolean("exportText",exportText);super.onSaveInstanceState(outState)
    }
    override fun onResume() { super.onResume(); if (content != null) { renderBooks(); refreshLegacyCopies() } }
    override fun onDestroy() { legacyScan++;io.shutdown(); super.onDestroy() }
    private fun refreshLegacyCopies() {
        val serial=++legacyScan
        val target=File(filesDir,"legacy-import")
        if(!File(target,"migration.json").isFile) return
        io.execute {
            val entries:List<ImportedLegacyEntry>
            val error:String?
            try {
                entries=LegacyImportedIndex.read(File(filesDir,"legacy-snapshots/flutter-snapshot-v1"),target)
                error=null
            } catch(e:Exception) {
                runOnUiThread {
                    if(!isFinishing && !isDestroyed && serial==legacyScan) {
                        legacyProblem="Copies Flutter indisponibles : ${e.message ?: "erreur"}. Données conservées."
                        legacyCopies=emptyList();renderBooks()
                    }
                }
                return@execute
            }
            runOnUiThread {
                if(!isFinishing && !isDestroyed && serial==legacyScan) {legacyCopies=entries;legacyProblem=error;renderBooks()}
            }
        }
    }
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun text(value: String, size: Float, color: Int = Appearance.text(this)) = TextView(this).apply { text=value; textSize=size; setTextColor(color) }
    private fun button(label: String, action: () -> Unit) = Button(this).apply { text=label; isAllCaps=false; setOnClickListener { action() } }
    private fun message(value: String) { if (!isFinishing && !isDestroyed) Toast.makeText(this,value,Toast.LENGTH_LONG).show() }

    private fun showLibrary() {
        val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(Appearance.surface(this@MainActivity)) }
        val head = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(24),dp(20),dp(18)); setBackgroundColor(0xff1d2b22.toInt()) }
        head.addView(text("ÉPINAL · PROTOTYPE KOTLIN",12f,0xffb2c8ad.toInt()))
        head.addView(text("Votre bibliothèque",26f,Color.WHITE))
        head.addView(text("Version expérimentale et incomplète. L’application stable est indépendante.",13f,0xffd6e2d3.toInt()))
        if (packageName == "com.epinal.reader.romanstest") {
            head.addView(text("Mise à jour test : les données Flutter restent en place mais ne sont pas encore toutes utilisables. Ne désinstallez pas l’application.",13f,0xffd6e2d3.toInt()))
        }
        root.addView(head)
        val actions=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; setPadding(dp(12),dp(6),dp(12),0) }
        actions.addView(button("Importer EPUB") { pickBook() },LinearLayout.LayoutParams(0,dp(50),1f))
        actions.addView(button("Romans en ligne") { startActivity(Intent(this, CatalogActivity::class.java)) },LinearLayout.LayoutParams(0,dp(50),1f))
        root.addView(actions)
        val tools=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        tools.addView(button("Catégories") {startActivity(Intent(this,CategoriesActivity::class.java))},LinearLayout.LayoutParams(0,dp(50),1f))
        tools.addView(button("Opérations") {startActivity(Intent(this,OperationsActivity::class.java))},LinearLayout.LayoutParams(0,dp(50),1f))
        tools.addView(button("Paramètres") {startActivity(Intent(this,SettingsActivity::class.java))},LinearLayout.LayoutParams(0,dp(50),1f))
        root.addView(tools)
        val extra=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        if(packageName=="com.epinal.reader.romanstest") extra.addView(button("Mises à jour test") {startActivity(Intent(this,TestUpdaterActivity::class.java))},LinearLayout.LayoutParams(0,dp(50),1f))
        if(getSharedPreferences("FlutterSharedPreferences",MODE_PRIVATE).contains("flutter.library.v2") ||
            File(applicationInfo.dataDir,"app_flutter/novel-operations/status.json").isFile) {
            extra.addView(button("Préparer la migration Flutter") {startActivity(Intent(this,MigrationActivity::class.java))},LinearLayout.LayoutParams(0,dp(50),1f))
        }
        if(extra.childCount>0) root.addView(extra)
        val search=EditText(this).apply { hint="Rechercher un livre"; setSingleLine(true); setText(query); setPadding(dp(20),0,dp(20),0) }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { query=s?.toString().orEmpty(); renderBooks() }
            override fun afterTextChanged(s: Editable?) {}
        })
        root.addView(search,LinearLayout.LayoutParams(-1,dp(48)))
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(16)) }
        content=list
        root.addView(ScrollView(this).apply { addView(list) },LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root); renderBooks()
    }
    private fun renderBooks() {
        val list=content ?: return
        list.removeAllViews()
        val all = try { library.books() } catch (_: Exception) { list.addView(text("Bibliothèque illisible : aucun fichier n’a été modifié.",16f)); return }
        val filtered=all.filter { "${it.title} ${it.author}".contains(query,ignoreCase=true) }
        val legacyFiltered=legacyCopies.filter { "${it.book.title} ${it.book.author}".contains(query,ignoreCase=true) }
        list.addView(text("${filtered.size+legacyFiltered.size} livre(s)",12f))
        automaticStatus?.let {list.addView(text(it,14f))}
        legacyProblem?.let {list.addView(text(it,14f))}
        if (filtered.isEmpty() && legacyFiltered.isEmpty()) {
            val legacy=getSharedPreferences("FlutterSharedPreferences",MODE_PRIVATE).getString("flutter.library.v2",null)
            val note=if (legacy == null) "Importez un EPUB pour essayer le lecteur. La bibliothèque de la version stable n’est pas partagée avec ce prototype."
            else try { "Index Flutter détecté : ${LegacyLibrary.parse(legacy).size} livre(s), conservés en lecture seule." } catch (_: Exception) { "Index Flutter illisible ; aucune donnée n’a été modifiée." }
            list.addView(text(if (query.isNotBlank()) "Aucun livre trouvé." else note,16f).apply { setPadding(0,dp(30),0,0) })
        }
        if(filtered.size+legacyFiltered.size>400) list.addView(text("Affichage limité aux 400 premiers résultats ; utilisez la recherche.",14f))
        legacyFiltered.take(400).forEach { item ->
            val card=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(12),dp(14),dp(12));setBackgroundColor(Appearance.card(this@MainActivity))}
            val legacyTarget=File(filesDir,"legacy-import")
            val coverState=LegacyCoverStore.state(legacyTarget,item.book.id,item.book.hasCover)
            if(coverState!=LegacyCoverStore.CoverState.NONE) {
                val image=ImageView(this).apply {contentDescription="Couverture de ${item.book.title}";scaleType=ImageView.ScaleType.CENTER_CROP}
                card.addView(image,LinearLayout.LayoutParams(dp(64),dp(88)))
                val coverFile=if(coverState==LegacyCoverStore.CoverState.OVERLAY) LegacyCoverStore.coverFile(legacyTarget,item.book.id)
                    else File(filesDir,"legacy-snapshots/flutter-snapshot-v1/app_flutter/books/${item.book.id}.jpg")
                loadLegacyCover(item.book.id,image,coverFile)
            }
            card.addView(text(item.book.title,17f));card.addView(text(item.book.author.ifBlank {"Auteur inconnu"},13f,Appearance.secondary(this)))
            if(item.nativeId!=null) {
                card.addView(button("Ouvrir la copie Flutter · lecteur CFI") {startActivity(Intent(this,CfiReaderActivity::class.java).putExtra("legacyId",item.book.id))})
                card.addView(button("Exporter la copie EPUB") {requestExport(item.book.id,item.book.title,true)})
                if(item.book.onlineSlug!=null) card.addView(button("Exporter en texte") {requestExport(item.book.id,item.book.title,true,true)})
                card.addView(button("Mettre à jour le livre") {startActivity(Intent(this,EditionUpdateActivity::class.java).putExtra("legacyId",item.book.id))})
                val copyId=item.nativeId
                if(copyId!=null) {
                    val copyFile=File(filesDir,"legacy-import/native-library/books/$copyId.epub")
                    card.addView(button("Transférer la position") {transferCardPosition(item.book.id,copyFile)})
                    card.addView(button("Rétablir la version précédente") {confirmRestoreCard("legacy:${item.book.id}",copyFile,copyId)})
                    card.addView(button("Choisir une image de couverture") {chooseCover(item.book.id,true)})
                    card.addView(button("Restaurer la couverture EPUB") {restoreLegacyCover(item.book.id,copyId)})
                }
            } else {
                card.addView(text(if(item.status=="pending") "CHAPITRES NON TÉLÉCHARGÉS · conservé depuis Flutter" else "Copie indisponible : ${item.status} · original conservé",13f))
                if(item.status=="pending" && item.book.onlineSlug!=null) {
                    card.isClickable=true;card.isFocusable=true;card.contentDescription="Ouvrir ${item.book.title}"
                    card.setOnClickListener {openPendingChapters(item.book)}
                    card.addView(button("Télécharger les chapitres") {confirmPendingDownload(item.book.id)})
                }
                card.addView(button("Choisir une image de couverture") {chooseCover(item.book.id,true)})
            }
            card.addView(button("Retirer le livre") {confirmRemoveLegacy(item.book.id)})
            list.addView(card,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(10)})
        }
        filtered.take((400-legacyFiltered.size).coerceAtLeast(0)).forEach { book ->
            val card=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(14),dp(12),dp(14),dp(12)); setBackgroundColor(Appearance.card(this@MainActivity)); isClickable=true; isFocusable=true; contentDescription="Ouvrir ${book.title}"; setOnClickListener { openBook(book) } }
            if(book.hasCover) {
                val image=ImageView(this).apply {contentDescription="Couverture de ${book.title}";scaleType=ImageView.ScaleType.CENTER_CROP}
                card.addView(image,LinearLayout.LayoutParams(dp(64),dp(88)))
                loadNativeCover(book.id,image)
            }
            card.addView(text(book.title,17f)); card.addView(text(book.author.ifBlank { "Auteur inconnu" },13f,Appearance.secondary(this)))
            card.addView(button("Ouvrir le lecteur CFI") { startActivity(Intent(this,CfiReaderActivity::class.java).putExtra("bookId",book.id)) })
            card.addView(button("Exporter EPUB") {requestExport(book.id,book.title,false)})
            card.addView(button("Exporter en texte") {requestExport(book.id,book.title,false,true)})
            card.addView(button("Mettre à jour le livre") {startActivity(Intent(this,EditionUpdateActivity::class.java).putExtra("bookId",book.id))})
            card.addView(button("Transférer la position") {transferCardPosition("native.${book.id}",library.file(book))})
            card.addView(button("Rétablir la version précédente") {confirmRestoreCard("native:${book.id}",library.file(book),book.id)})
            card.addView(button("Choisir une image de couverture") {chooseCover(book.id)})
            card.addView(button("Restaurer la couverture EPUB") {restoreCover(book.id)})
            card.addView(button("Retirer le livre") {confirmRemoveNative(book.id)})
            list.addView(card,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        }
    }
    private fun loadLegacyCover(id:String,image:ImageView,file:File) {
        covers.get(id)?.let {image.setImageBitmap(it);return}
        if(!Regex("^[A-Za-z0-9-]{1,128}$").matches(id)) return
        io.execute {
            try {
                if(!file.isFile || file.length() !in 1..(12L*1024*1024)) return@execute
                val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                BitmapFactory.decodeFile(file.absolutePath,bounds)
                if(bounds.outWidth !in 1..16000 || bounds.outHeight !in 1..16000) return@execute
                val size=dp(100).coerceAtLeast(1);var sample=1
                while(bounds.outWidth/sample>size*2 || bounds.outHeight/sample>size*2) sample*=2
                val decoded=BitmapFactory.decodeFile(file.absolutePath,BitmapFactory.Options().apply {inSampleSize=sample}) ?: return@execute
                covers.put(id,decoded)
                runOnUiThread {if(!isFinishing && !isDestroyed && image.isAttachedToWindow) image.setImageBitmap(decoded)}
            } catch (_:Exception) { /* a damaged cover must never prevent reading */ }
        }
    }
    private fun openBook(book: NativeBook) {
        startActivity(Intent(this,CfiReaderActivity::class.java).putExtra("bookId",book.id))
    }
    private fun loadNativeCover(id:String,image:ImageView) {
        val key="native:$id"
        covers.get(key)?.let {image.setImageBitmap(it);return}
        io.execute {
            try {
                val file=library.coverFile(id)
                if(!file.isFile || file.length() !in 1..(12L*1024*1024)) return@execute
                val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                BitmapFactory.decodeFile(file.absolutePath,bounds)
                if(bounds.outWidth !in 1..16000 || bounds.outHeight !in 1..16000) return@execute
                val size=dp(100).coerceAtLeast(1);var sample=1
                while(bounds.outWidth/sample>size*2 || bounds.outHeight/sample>size*2) sample*=2
                val decoded=BitmapFactory.decodeFile(file.absolutePath,BitmapFactory.Options().apply {inSampleSize=sample}) ?: return@execute
                covers.put(key,decoded)
                runOnUiThread {if(!isFinishing && !isDestroyed && image.isAttachedToWindow) image.setImageBitmap(decoded)}
            } catch (_:Exception) { /* a damaged cover must never prevent reading */ }
        }
    }
    private fun chooseCover(id:String, legacy:Boolean=false) {
        if(busy) return
        coverPickId=id
        coverPickLegacy=legacy
        val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        try { @Suppress("DEPRECATION") startActivityForResult(intent,PICK_COVER) }
        catch(_:Exception) {coverPickId=null;message("Sélecteur de fichiers indisponible.")}
    }
    private fun restoreCover(id:String) {
        if(busy) return
        busy=true
        io.execute {
            val error=try {
                val restored=library.restoreCover(id)
                runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed){covers.remove("native:$id");renderBooks();message(if(restored) "Couverture originale restaurée." else "Aucune couverture dans ce livre.")}}
                null
            } catch(e:Exception) {e.message ?: "erreur"}
            if(error!=null) runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed) message("Impossible de restaurer la couverture : $error")}
        }
    }
    private fun restoreLegacyCover(id:String, copyId:String) {
        if(busy) return
        busy=true
        io.execute {
            val error=try {
                val target=File(filesDir,"legacy-import")
                val epub=File(target,"native-library/books/$copyId.epub")
                val restored=LegacyCoverStore.restoreFromEpub(target,id,epub)
                runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed){covers.remove(id);renderBooks();message(if(restored) "Couverture originale restaurée." else "Aucune couverture dans ce livre.")}}
                null
            } catch(e:Exception) {e.message ?: "erreur"}
            if(error!=null) runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed) message("Impossible de restaurer la couverture : $error")}
        }
    }
    /** Flutter's prepareCover: bounds checks, orientation baked, long side 1200, JPEG 80. */
    private fun processCover(bytes:ByteArray):ByteArray {
        if(bytes.isEmpty() || bytes.size>12*1024*1024) throw IllegalStateException("L’image doit faire moins de 12 Mo.")
        val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        val w=bounds.outWidth;val h=bounds.outHeight
        if(w<=0 || h<=0 || w.toLong()*h>20_000_000L || w>10000 || h>10000) throw IllegalStateException("Image invalide ou trop grande.")
        var sample=1
        while(w/sample>2400 || h/sample>2400) sample*=2
        var bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply {inSampleSize=sample}) ?: throw IllegalStateException("Image illisible.")
        val orientation=try {ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)} catch(_:Exception) {ExifInterface.ORIENTATION_NORMAL}
        val degrees=when(orientation) {
            ExifInterface.ORIENTATION_ROTATE_90->90f
            ExifInterface.ORIENTATION_ROTATE_180->180f
            ExifInterface.ORIENTATION_ROTATE_270->270f
            else->0f
        }
        if(degrees!=0f) {
            val matrix=Matrix().apply {postRotate(degrees)}
            val rotated=Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,matrix,true)
            if(rotated!==bitmap){bitmap.recycle();bitmap=rotated}
        }
        val maxSide=maxOf(bitmap.width,bitmap.height)
        if(maxSide>1200) {
            val scale=1200f/maxSide
            val scaled=Bitmap.createScaledBitmap(bitmap,maxOf(1,(bitmap.width*scale).toInt()),maxOf(1,(bitmap.height*scale).toInt()),true)
            if(scaled!==bitmap){bitmap.recycle();bitmap=scaled}
        }
        val out=ByteArrayOutputStream()
        val compressed=bitmap.compress(Bitmap.CompressFormat.JPEG,80,out)
        bitmap.recycle()
        if(!compressed) throw IllegalStateException("Image illisible.")
        val result=out.toByteArray()
        if(result.isEmpty()) throw IllegalStateException("Image illisible.")
        return result
    }
    private fun validReaderCfi(s:String)=s.length in 10..8191 && s.startsWith("epubcfi(") && s.endsWith(")")
    /** Flutter's card menu: create or receive an EPINAL1 position code for the same edition. */
    private fun transferCardPosition(key:String,file:File) {
        if(busy) return
        AlertDialog.Builder(this).setTitle("Transférer la position")
            .setMessage("Pour la même édition EPUB sur les deux appareils.\n\nCréer un code : envoyer ma position à un autre appareil.\nRecevoir un code : reprendre une position reçue.")
            .setItems(arrayOf("Créer un code","Recevoir un code")) {_,which ->
                if(which==0) createCardCode(key,file) else enterCardCode(key,file)
            }.setNegativeButton("Annuler",null).show()
    }
    private fun createCardCode(key:String,file:File) {
        if(busy) return
        val prefs=getSharedPreferences("experimental-cfi-reader",MODE_PRIVATE)
        val cfi=prefs.getString("$key.cfi",null)
        if(cfi.isNullOrEmpty() || !validReaderCfi(cfi)) {message("Ouvrez d’abord ce livre et avancez jusqu’à votre position de lecture.");return}
        busy=true;message("Création du code…")
        io.execute {
            val error=try {
                if(!file.isFile || file.length() !in 1..(100L*1024*1024)) throw IllegalStateException("Livre indisponible.")
                val hash=ReadingPositionCode.hashFile(file)
                val progress=(prefs.getString("$key.liveProgress",null) ?: prefs.getString("$key.progress",null))?.toDoubleOrNull()?.takeIf {it in 0.0..1.0} ?: 0.0
                val code=ReadingPositionCode(hash,cfi,progress).encode()
                runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed) {
                    val field=EditText(this).apply {setText(code);setTextIsSelectable(true);setMinLines(3);setMaxLines(6)}
                    AlertDialog.Builder(this).setTitle("Code de lecture").setMessage("Utilisez exactement le même fichier EPUB sur l’autre appareil.").setView(field)
                        .setNegativeButton("Fermer",null).setPositiveButton("Copier") {_,_-> (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Position de lecture",code));message("Code copié. Envoyez-le à l’autre appareil.")}.show()
                }}
                null
            } catch(e:Exception) {e.message ?: "erreur"}
            if(error!=null) runOnUiThread {busy=false;message("Impossible de créer le code : $error")}
        }
    }
    private fun enterCardCode(key:String,file:File) {
        if(busy) return
        val field=EditText(this).apply {hint="Code EPINAL1";setMinLines(3);setMaxLines(6)}
        AlertDialog.Builder(this).setTitle("Utiliser un code de lecture").setView(field).setNegativeButton("Annuler",null)
            .setPositiveButton("Appliquer") {_,_-> applyCardCode(key,file,field.text.toString())}.show()
    }
    private fun applyCardCode(key:String,file:File,raw:String) {
        if(busy) return
        busy=true;message("Vérification du code…")
        io.execute {
            val error=try {
                val code=ReadingPositionCode.decode(raw.trim()).verifyFile(file)
                val prefs=getSharedPreferences("experimental-cfi-reader",MODE_PRIVATE)
                if(!prefs.edit().putString("$key.cfi",code.cfi).putString("$key.progress",code.progress.toString()).putString("$key.liveProgress",code.progress.toString()).commit())
                    throw IllegalStateException("Enregistrement impossible ; position conservée.")
                runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed) message("Position reçue. Ouvrez le livre pour reprendre la lecture.")}
                null
            } catch(e:Exception) {e.message ?: "erreur"}
            if(error!=null) runOnUiThread {busy=false;message("Code refusé : $error. Position conservée.")}
        }
    }
    /** Flutter's card menu: restore the previous edition after a confirmed dialog. */
    private fun confirmRestoreCard(identity:String,base:File,hash:String) {
        if(busy) return
        busy=true
        io.execute {
            val error=try {
                val store=EditionStore(File(filesDir,"edition-overlays"))
                val view=store.current(identity,base,hash)
                runOnUiThread {busy=false;if(isFinishing||isDestroyed) return@runOnUiThread
                    when {
                        !view.hasPrevious -> message("Aucune version précédente disponible.")
                        view.pendingResume!=null -> message("Ouvrez d’abord le livre restauré pour retrouver sa position.")
                        else -> AlertDialog.Builder(this).setTitle("Rétablir la version précédente ?")
                            .setMessage("La dernière suite ajoutée ne sera plus dans le livre. La position précédente sera rétablie. Les annotations restent enregistrées, mais celles ajoutées dans la suite pourraient ne plus correspondre.")
                            .setNegativeButton("Annuler",null).setPositiveButton("Rétablir") {_,_-> restoreCard(identity,base,hash)}.show()
                    }}
                null
            } catch(e:Exception) {e.message ?: "erreur"}
            if(error!=null) runOnUiThread {busy=false;message("Version précédente indisponible : $error")}
        }
    }
    private fun restoreCard(identity:String,base:File,hash:String) {
        if(busy) return
        busy=true
        io.execute {
            val error=try {
                EditionStore(File(filesDir,"edition-overlays")).restore(identity,base,hash)
                runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed) message("Version précédente rétablie.")}
                null
            } catch(e:Exception) {e.message ?: "erreur"}
            if(error!=null) runOnUiThread {busy=false;message("Restauration impossible : $error. Fichiers conservés.")}
        }
    }
    /** Pending Flutter books open their online chapter list, like the Flutter detail page. */
    private fun openPendingChapters(book: LegacyBook) {
        val slug=book.onlineSlug ?: return
        val json=org.json.JSONObject(book.originalJson)
        startActivity(Intent(this,OnlineChaptersActivity::class.java)
            .putExtra("slug",slug).putExtra("title",book.title.take(300)).putExtra("author",book.author.take(300))
            .putExtra("description",json.optString("onlineDescription").take(10000))
            .putExtra("count",json.optInt("onlineChapterCount",0).coerceAtLeast(0))
            .putExtra("cover",json.optString("onlineCoverUrl").take(2000)))
    }
    private fun confirmPendingDownload(id: String) {
        AlertDialog.Builder(this).setTitle("Télécharger les chapitres ?")
            .setMessage("Le roman sera téléchargé en arrière-plan. Vous pourrez suivre, reprendre ou finaliser l’opération depuis Opérations. Les données Flutter restent inchangées.")
            .setNegativeButton("Annuler",null).setPositiveButton("Télécharger") {_,_->
                io.execute {
                    try {
                        val launch=PendingChapterDownload.prepareAndLaunch(this,id)
                        runOnUiThread {if(!isFinishing&&!isDestroyed) {
                            message(if(launch.state=="ready") "Téléchargement déjà prêt ; finalisation dans Opérations." else if(launch.created) "Téléchargement démarré." else "Téléchargement repris.")
                            startActivity(Intent(this,OperationsActivity::class.java))
                        }}
                    } catch(e:Exception) {runOnUiThread {if(!isFinishing&&!isDestroyed) message("Téléchargement impossible : ${e.message}")}}
                }
            }.show()
    }
    private fun confirmRemoveNative(id: String) {
        AlertDialog.Builder(this).setTitle("Retirer ce livre ?")
            .setMessage("Le livre et ses annotations seront retirés de l’application. Le fichier d’origine ne sera pas supprimé.")
            .setNegativeButton("Annuler",null).setPositiveButton("Retirer") {_,_->
                if(busy) return@setPositiveButton
                busy=true
                io.execute {
                    val error=try {BookRemoval.removeNative(applicationContext,id);null} catch(e:Exception) {e.message ?: "erreur"}
                    runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed) {
                        renderBooks()
                        message(if(error==null) "Livre retiré." else if(error.startsWith("Livre retiré")) error else "Retrait impossible : $error")
                    }}
                }
            }.show()
    }
    private fun confirmRemoveLegacy(id: String) {
        AlertDialog.Builder(this).setTitle("Retirer ce livre ?")
            .setMessage("La copie Kotlin sera retirée de la bibliothèque. L’original conservé dans la sauvegarde Flutter ne sera pas modifié.")
            .setNegativeButton("Annuler",null).setPositiveButton("Retirer") {_,_->
                if(busy) return@setPositiveButton
                busy=true
                io.execute {
                    val error=try {BookRemoval.removeLegacy(applicationContext,id);null} catch(e:Exception) {e.message ?: "erreur"}
                    runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed) {
                        refreshLegacyCopies()
                        message(if(error==null) "Livre retiré." else if(error.startsWith("Livre retiré")) error else "Retrait impossible : $error")
                    }}
                }
            }.show()
    }
    private fun pickBook() {
        if (busy) return
        val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("application/epub+zip","application/octet-stream"))
        try { @Suppress("DEPRECATION") startActivityForResult(intent,PICK_BOOK) } catch (_: Exception) { message("Impossible d’ouvrir le sélecteur de fichiers.") }
    }
    private fun requestExport(id:String,title:String,legacy:Boolean,asText:Boolean=false) {
        if(busy) return
        exportId=id;exportLegacy=legacy;exportText=asText
        val name=BookExportName.fromTitle(title)
        val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if(asText) "text/plain" else "application/epub+zip").putExtra(Intent.EXTRA_TITLE,if(asText) name.removeSuffix(".epub")+".txt" else name)
        try { @Suppress("DEPRECATION") startActivityForResult(intent,EXPORT_BOOK) }
        catch(_:Exception) {exportId=null;message("Sélecteur de fichiers indisponible.")}
    }
    @Deprecated("Android activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==EXPORT_BOOK) {
            val id=exportId;val legacy=exportLegacy;val asText=exportText;exportId=null
            val uri=data?.data
            if(resultCode!=RESULT_OK || uri==null || id==null || busy) return
            busy=true;message("Export du livre…")
            io.execute {
                try {
                    val nativeId=if(legacy) LegacyImportedIndex.read(File(filesDir,"legacy-snapshots/flutter-snapshot-v1"),File(filesDir,"legacy-import"))
                        .firstOrNull {it.book.id==id}?.nativeId ?: throw IllegalStateException("Copie introuvable.") else id
                    val books=NativeLibrary(if(legacy) File(filesDir,"legacy-import/native-library") else File(filesDir,"native-library"))
                    val book=books.books().firstOrNull {it.id==nativeId} ?: throw IllegalStateException("Livre introuvable.")
                    val identity=if(legacy) "legacy:$id" else "native:$id"
                    val edition=EditionStore(File(filesDir,"edition-overlays")).current(identity,books.file(book),book.id)
                    val file=edition.file
                    if(asText) {
                        val text=NovelText.export(file)
                        if(ReadingPositionCode.hashFile(file)!=edition.hash) throw IllegalStateException("Le livre a changé pendant l’export.")
                        contentResolver.openOutputStream(uri,"w")?.use {it.write(text);it.flush()} ?: throw IllegalStateException("Destination inaccessible.")
                    } else {
                        val hash=MessageDigest.getInstance("SHA-256")
                        contentResolver.openOutputStream(uri,"w")?.use { output -> file.inputStream().use { input ->
                            val buffer=ByteArray(8192)
                            while(true) {val n=input.read(buffer);if(n<0)break;hash.update(buffer,0,n);output.write(buffer,0,n)}
                            output.flush()
                        } } ?: throw IllegalStateException("Destination inaccessible.")
                        val written=hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
                        if(written!=edition.hash) throw IllegalStateException("Le livre a changé pendant l’export.")
                    }
                    runOnUiThread {busy=false;message("Livre exporté.")}
                } catch(e:Exception) {runOnUiThread {busy=false;message("Export impossible : ${e.message}. Le fichier choisi peut être incomplet.")}}
            }
            return
        }
        if (requestCode == PICK_COVER) {
            val id=coverPickId;coverPickId=null
            val coverLegacy=coverPickLegacy;coverPickLegacy=false
            val coverUri=data?.data
            if(resultCode!=RESULT_OK || coverUri==null || id==null || busy) return
            busy=true
            message("Préparation de la couverture…")
            io.execute {
                val error=try {
                    val bytes=contentResolver.openInputStream(coverUri)?.use {input ->
                        val out=ByteArrayOutputStream()
                        val buffer=ByteArray(8192)
                        var total=0L
                        while(true) {
                            val n=input.read(buffer);if(n<0)break
                            total+=n
                            if(total>12L*1024*1024) throw IllegalStateException("L’image doit faire moins de 12 Mo.")
                            out.write(buffer,0,n)
                        }
                        out.toByteArray()
                    } ?: throw IllegalStateException("Fichier inaccessible.")
                    val processed=processCover(bytes)
                    if(coverLegacy) {
                        LegacyCoverStore.set(File(filesDir,"legacy-import"),id,processed)
                        runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed){covers.remove(id);renderBooks();message("Couverture mise à jour.")}}
                    } else {
                        library.setCover(id,processed)
                        runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed){covers.remove("native:$id");renderBooks();message("Couverture mise à jour.")}}
                    }
                    null
                } catch(e:Exception) {e.message ?: "erreur"}
                if(error!=null) runOnUiThread {busy=false;if(!isFinishing&&!isDestroyed) message("Image refusée : $error")}
            }
            return
        }
        val uri=data?.data ?: return
        if (requestCode != PICK_BOOK || resultCode != RESULT_OK || busy) return
        busy=true
        message("Import du livre…")
        io.execute {
            try {
                val result=contentResolver.openInputStream(uri)?.use { library.import(it) } ?: throw IllegalStateException("Fichier inaccessible.")
                runOnUiThread { busy=false; if (!isFinishing && !isDestroyed) { renderBooks(); message("Livre ajouté : ${result.title}") } }
            } catch (e: Exception) { runOnUiThread { busy=false; message("Import impossible : ${e.message ?: "EPUB invalide"}") } }
        }
    }
}
