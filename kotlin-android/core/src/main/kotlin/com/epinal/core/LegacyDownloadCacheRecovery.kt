package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.UUID

/** Convert verified Flutter chapter caches into a NEW Kotlin cache. No operation is started here. */
object LegacyDownloadCacheRecovery {
    private val lock=Any()
    private fun within(child:File,parent:File)=child.path==parent.path || child.path.startsWith(parent.path+File.separator)
    // Match Dart jsonEncode for titles; mismatch of any encoding/number is rejected, never guessed.
    private fun quote(s:String):String {
        val result=StringBuilder("\"")
        for (c in s) when(c) {
            '"' -> result.append("\\\""); '\\' -> result.append("\\\\"); '\b' -> result.append("\\b")
            '\u000c' -> result.append("\\f"); '\n' -> result.append("\\n"); '\r' -> result.append("\\r"); '\t' -> result.append("\\t")
            else -> if(c.code<32) result.append("\\u%04x".format(c.code)) else result.append(c)
        }
        return result.append('"').toString()
    }
    fun flutterManifest(chapters:List<Chapter>):String {
        if (chapters.isEmpty() || chapters.size>4900) throw IOException("Liste de chapitres invalide.")
        val numbers=chapters.map { chapter ->
            val n=BigDecimal(chapter.number).stripTrailingZeros()
            if(n.toPlainString()!=chapter.number) throw IOException("Numéro non canonique.")
            n
        }
        if(numbers.toSet().size!=numbers.size || numbers.zipWithNext().any {it.first>=it.second}) throw IOException("Liste de chapitres non ordonnée.")
        val json=chapters.joinToString(",",prefix="[",postfix="]") { "[${it.number},${quote(it.title)}]" }
        return MessageDigest.getInstance("SHA-256").digest(json.toByteArray(Charsets.UTF_8)).joinToString("") {"%02x".format(it.toInt() and 255)}
    }
    /** The caller must supply the current, freshly fetched chapter list and ensure no concurrent writer. */
    fun recover(snapshot:File, slug:String, chapters:List<Chapter>, refresh:Boolean, destinationRoot:File):Int = synchronized(lock) {
        NovelApi.validSlug(slug)
        val source=snapshot.canonicalFile;val root=destinationRoot.canonicalFile
        if(within(source,root) || within(root,source)) throw IOException("Dossiers de cache incompatibles.")
        LegacySnapshot.verify(source)
        val manifest=JSONObject(File(source,"manifest.json").readText(Charsets.UTF_8)).getJSONArray("files")
        val saved=(0 until manifest.length()).map {manifest.getJSONObject(it).getString("path")}.toSet()
        val prefix="novel-downloads/$slug/"
        if(prefix+"manifest.json" !in saved) throw IOException("Manifeste Flutter absent.")
        val legacyDir=File(source,"app_flutter/$prefix")
        val old=JSONObject(File(legacyDir,"manifest.json").readText(Charsets.UTF_8))
        if(old.optString("hash")!=flutterManifest(chapters) || !old.has("refresh") || old.getBoolean("refresh")!=refresh)
            throw IOException("La liste ou le mode des chapitres a changé ; cache Flutter conservé.")
        if(!root.exists() && !root.mkdirs()) throw IOException("Dossier de cache inaccessible.")
        val dest=File(root,slug)
        if(dest.exists()) throw IOException("Un cache Kotlin existe déjà ; aucun remplacement effectué.")
        val stage=File(root,".recovery-${UUID.randomUUID()}.tmp")
        if(!stage.mkdir()) throw IOException("Dossier de préparation inaccessible.")
        try {
            val cache=DownloadCache(stage);cache.prepare(slug,chapters,refresh)
            var count=0
            for(chapter in chapters) {
                val relative=prefix+chapter.number+".json"
                if(relative !in saved) continue
                val file=File(legacyDir,chapter.number+".json")
                if(!file.isFile || file.length()>8L*1024*1024) throw IOException("Chapitre Flutter illisible ou trop volumineux.")
                val array=JSONArray(file.readText(Charsets.UTF_8))
                val paragraphs=(0 until array.length()).map { i -> array.get(i) as? String ?: throw IOException("Chapitre Flutter invalide.") }
                cache.save(slug,chapter,paragraphs);count++
            }
            if(dest.exists() || !File(stage,slug).renameTo(dest)) throw IOException("Activation du cache impossible.")
            count
        } finally {stage.deleteRecursively()}
    }
}
