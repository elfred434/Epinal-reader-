package com.epinal.reader

import android.content.Context
import com.epinal.core.EditionStore
import com.epinal.core.EpubArchive
import com.epinal.core.LegacyImportedIndex
import com.epinal.core.NativeLibrary
import com.epinal.core.NovelApi
import com.epinal.core.ReadingPositionCode
import java.io.File
import java.io.IOException

/** Resolve a roman slug to a single stable library identity, without changing either library. */
object OnlineBookLookup {
    data class Match(val identity:String,val ready:Boolean,val file:File?,val hash:String?)
    fun find(context:Context,slug:String):Match? {
        NovelApi.validSlug(slug)
        val files=context.filesDir;val found=mutableListOf<Match>()
        val snapshot=File(files,"legacy-snapshots/flutter-snapshot-v1");val target=File(files,"legacy-import")
        if(AutomaticFlutterMigration.needsMigration(context) && !File(target,"migration.json").isFile) throw IOException("Préparation des copies Flutter en cours ; réessayez.")
        if(File(target,"migration.json").isFile) {
            val link=context.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE).all["flutter.novelreader.book.$slug"] as? String
            val library=NativeLibrary(File(target,"native-library"))
            for(entry in LegacyImportedIndex.read(snapshot,target).filter {it.book.onlineSlug==slug || (link!=null && it.book.id==link)}) {
                val id=entry.nativeId
                if(id==null) found.add(Match("legacy:${entry.book.id}",false,null,null))
                else {
                    val b=library.books().firstOrNull {it.id==id} ?: throw IOException("Copie Flutter introuvable.")
                    val edition=EditionStore(File(files,"edition-overlays")).current("legacy:${entry.book.id}",library.file(b),id)
                    found.add(Match("legacy:${entry.book.id}",true,edition.file,edition.hash))
                }
            }
        }
        val native=NativeLibrary(File(files,"native-library"))
        for(book in native.books()) {
            val file=native.file(book)
            // Parse first: a full hash of every library book on each lookup is needlessly expensive.
            // The matched book is still hash-verified before it can be linked.
            if(EpubArchive(file).novelSlug()!=slug) continue
            if(ReadingPositionCode.hashFile(file)!=book.id) throw IOException("Livre local altéré ; aucune modification effectuée.")
            val edition=EditionStore(File(files,"edition-overlays")).current("native:${book.id}",file,book.id)
            found.add(Match("native:${book.id}",true,edition.file,edition.hash))
        }
        if(found.size>1) throw IOException("Plusieurs livres correspondent à ce roman ; choisissez le livre depuis la bibliothèque.")
        return found.singleOrNull()
    }
}
