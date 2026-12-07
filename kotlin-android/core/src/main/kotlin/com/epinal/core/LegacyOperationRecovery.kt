package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Prepares a NEW-book Flutter operation in isolated Kotlin storage, never edits Flutter files. */
object LegacyOperationRecovery {
    private val lock=Any()
    data class Candidate(val novel:Novel,val state:String,val restart:Boolean,val origin:String)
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
        if (!state.isNull("bookId") && (state.opt("bookId") !is String || state.optString("bookId").isNotBlank())) throw IOException("Les mises à jour de livres existants ne sont pas encore prises en charge ; original conservé.")
        if (state.has("refresh") && state.opt("refresh") !is Boolean) throw IOException("Mode de téléchargement invalide.")
        if (state.has("restart") && state.opt("restart") !is Boolean) throw IOException("Mode de reprise invalide.")
        if (state.optBoolean("refresh",false)) throw IOException("Les mises à jour de livres existants ne sont pas encore prises en charge ; original conservé.")
        val slug=NovelApi.validSlug(state.getString("slug"))
        val title=state.getString("title").take(300)
        val novel=Novel(slug,title,state.optString("author","").take(300),state.optString("description","").take(10000),
            state.optInt("chapterCount",0).coerceAtLeast(0),state.optString("coverImageUrl","").take(2000))
        return Candidate(novel,status,state.optBoolean("restart",false),digest(manifestBytes))
    }
    /** Caller ensures the service is not running. Fetching a fresh chapter list may fail offline. */
    fun prepare(snapshot:File,cacheRoot:File,store:NovelJobStore,source:NovelSource):Candidate = synchronized(lock) {
        val candidate=inspect(snapshot)
        val current=store.read()
        if(current!=null && (current.optString("legacyOrigin")!=candidate.origin || current.optString("slug")!=candidate.novel.slug))
            throw IOException("Une autre opération Kotlin existe ; aucune modification effectuée.")
        if(candidate.state=="ready") {
            val file=File(snapshot,"app_flutter/novel-operations/result.epub")
            val manifest=JSONObject(File(snapshot,"manifest.json").readText(Charsets.UTF_8)).getJSONArray("files")
            val expected=(0 until manifest.length()).map {manifest.getJSONObject(it)}.firstOrNull {it.getString("path")=="novel-operations/result.epub"}?.optString("sha256")
            if(expected==null || !file.isFile || file.length() !in 1..(50L*1024*1024)) throw IOException("Résultat Flutter absent ou trop volumineux.")
            EpubArchive(file).metadata()
            val bytes=file.readBytes()
            if(digest(bytes)!=expected) throw IOException("Résultat Flutter altéré ; original conservé.")
            if(current==null) store.create(candidate.novel,false,candidate.origin)
            val now=store.read() ?: throw IOException("État absent.")
            if(now.optString("state") == "ready") {
                if(!store.resultFile.isFile || digest(store.resultFile.readBytes())!=expected) throw IOException("Résultat Kotlin différent ; aucun remplacement effectué.")
            } else {
                val token=store.startRun()?.first ?: throw IOException("Opération non reprenable.")
                if(!store.saveRun(token,bytes)) throw IOException("Opération modifiée ; résultat d’origine conservé.")
            }
        } else {
            if(current==null) {
                if(!candidate.restart) {
                    val cacheManifest=File(snapshot,"app_flutter/novel-downloads/${candidate.novel.slug}/manifest.json")
                    if(cacheManifest.exists()) {
                        val chapters=source.chapters(candidate.novel.slug)
                        LegacyDownloadCacheRecovery.recover(snapshot,candidate.novel.slug,chapters,false,cacheRoot)
                    }
                } else if(File(cacheRoot,candidate.novel.slug).exists()) throw IOException("Un cache Kotlin existe ; redémarrage non effectué.")
                store.create(candidate.novel,false,candidate.origin)
            }
        }
        candidate
    }
}
