package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Prepares a NEW-book Flutter operation in isolated Kotlin storage, never edits Flutter files. */
object LegacyOperationRecovery {
    private val lock=Any()
    data class Candidate(val novel:Novel,val state:String,val restart:Boolean,val origin:String,val pendingBookId:String?,val refresh:Boolean=false,val updateIdentity:String?=null)
    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    fun inspect(snapshot:File):Candidate {
        LegacySnapshot.verify(snapshot)
        val manifestBytes=File(snapshot,"manifest.json").readBytes()
        val list=JSONObject(manifestBytes.toString(Charsets.UTF_8)).getJSONArray("files")
        val entries=(0 until list.length()).associate { i -> list.getJSONObject(i).let { it.getString("path") to it.getString("sha256") } }
        if("novel-operations/status.json" !in entries) throw IOException("Aucune opération Flutter dans la copie.")
        val file=File(snapshot,"app_flutter/novel-operations/status.json")
        if(!file.isFile || file.length()>100_000) throw IOException("État Flutter illisible.")
        val bytes=file.readBytes()
        if(digest(bytes)!=entries["novel-operations/status.json"]) throw IOException("État Flutter altéré.")
        val state=JSONObject(bytes.toString(Charsets.UTF_8))
        val status=state.optString("state")
        if(status !in setOf("queued","running","failed","cancelled","ready")) throw IOException("État d’opération non pris en charge.")
        val explicitId=if(state.isNull("bookId")) null else (state.opt("bookId") as? String)?.takeIf {it.isNotBlank()}
            ?: throw IOException("Identité Flutter invalide.")
        if (state.has("refresh") && state.opt("refresh") !is Boolean) throw IOException("Mode de téléchargement invalide.")
        if (state.has("restart") && state.opt("restart") !is Boolean) throw IOException("Mode de reprise invalide.")
        val isRefresh=state.optBoolean("refresh",false)
        val slug=NovelApi.validSlug(state.getString("slug"))
        val prefs=TypedPreferences.decode(File(snapshot,"preferences.json").readText(Charsets.UTF_8))
        val libraryValue=prefs["flutter.library.v2"] ?: "[]"
        if(libraryValue !is String) throw IOException("Index Flutter invalide.")
        val books=LegacyLibrary.parse(libraryValue)
        val link=prefs["flutter.novelreader.book.$slug"]
        if(link!=null && link !is String) throw IOException("Lien de roman invalide.")
        val related=books.filter {it.onlineSlug==slug || it.id==link}
        if(related.size>1) throw IOException("Plusieurs livres correspondent à cette opération ; originaux conservés.")
        val associated=if(explicitId!=null) {
            val book=books.firstOrNull {it.id==explicitId} ?: throw IOException("Livre Flutter d’origine introuvable.")
            if(related.any {it.id!=book.id}) throw IOException("Lien de roman ambigu.")
            book
        } else related.singleOrNull()
        if(link is String && link.isNotBlank() && (associated==null || associated.id!=link)) throw IOException("Lien de roman orphelin ou incohérent ; opération conservée.")
        // A refresh targets an EXISTING Flutter book: never materialize it as a new book.
        val refreshBookId=if(isRefresh) {
            val book=associated ?: throw IOException("Les mises à jour de livres existants ne sont pas encore prises en charge ; original conservé.")
            if(book.onlinePending || book.onlineSlug!=slug || "books/${book.id}.epub" !in entries)
                throw IOException("Les mises à jour de livres existants ne sont pas encore prises en charge ; original conservé.")
            book.id
        } else null
        val pendingId=if(isRefresh) null else associated?.let { book ->
            if(!book.onlinePending || book.onlineSlug!=slug || "books/${book.id}.epub" in entries)
                throw IOException("Les mises à jour de livres existants ne sont pas encore prises en charge ; original conservé.")
            book.id
        }
        val title=state.getString("title").take(300)
        val novel=Novel(slug,title,state.optString("author","").take(300),state.optString("description","").take(10000),
            state.optInt("chapterCount",0).coerceAtLeast(0),state.optString("coverImageUrl","").take(2000))
        return Candidate(novel,status,state.optBoolean("restart",false),digest(manifestBytes),pendingId,isRefresh,refreshBookId?.let{"legacy:$it"})
    }
    /** Caller ensures the service is not running. Fetching a fresh chapter list may fail offline. */
    fun prepare(snapshot:File,cacheRoot:File,store:NovelJobStore,source:NovelSource):Candidate = synchronized(lock) {
        val candidate=inspect(snapshot)
        val current=store.read()
        if(current!=null && (current.optString("legacyOrigin")!=candidate.origin || current.optString("slug")!=candidate.novel.slug || current.optString("legacyBookId")!=candidate.pendingBookId.orEmpty()))
            throw IOException("Une autre opération Kotlin existe ; aucune modification effectuée.")
        if(candidate.state=="ready") {
            val file=File(snapshot,"app_flutter/novel-operations/result.epub")
            val manifest=JSONObject(File(snapshot,"manifest.json").readText(Charsets.UTF_8)).getJSONArray("files")
            val expected=(0 until manifest.length()).map {manifest.getJSONObject(it)}.firstOrNull {it.getString("path")=="novel-operations/result.epub"}?.optString("sha256")
            if(expected==null || !file.isFile || file.length() !in 1..(50L*1024*1024)) throw IOException("Résultat Flutter absent ou trop volumineux.")
            EpubArchive(file).metadata()
            val bytes=file.readBytes()
            if(digest(bytes)!=expected) throw IOException("Résultat Flutter altéré ; original conservé.")
            if(current==null) store.create(candidate.novel,candidate.refresh,candidate.origin,candidate.pendingBookId,candidate.updateIdentity)
            store.stageLegacyResult(candidate.origin,candidate.novel.slug,bytes,candidate.pendingBookId)
        } else {
            if(current==null) {
                if(!candidate.restart) {
                    val cacheManifest=File(snapshot,"app_flutter/novel-downloads/${candidate.novel.slug}/manifest.json")
                    if(cacheManifest.exists()) {
                        val chapters=source.chapters(candidate.novel.slug)
                        LegacyDownloadCacheRecovery.recover(snapshot,candidate.novel.slug,chapters,candidate.refresh,cacheRoot)
                    }
                } else if(File(cacheRoot,candidate.novel.slug).exists()) throw IOException("Un cache Kotlin existe ; redémarrage non effectué.")
                store.create(candidate.novel,candidate.refresh,candidate.origin,candidate.pendingBookId,candidate.updateIdentity)
            }
        }
        candidate
    }
}
